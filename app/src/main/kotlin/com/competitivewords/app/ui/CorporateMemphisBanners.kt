package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.TileTheme

/**
 * Clean, high-contrast Corporate Memphis banner for the Sign-In screen.
 * Keeps a solid uncluttered container behind the left text column for guaranteed WCAG readability
 * across Light, Dark, and High-Contrast themes, while featuring a crisp flat crossword board grid,
 * bonus squares, intersecting word tiles, and a wooden tile rack on the right side.
 */
@Composable
fun AuthCorporateMemphisBanner(
    modifier: Modifier = Modifier
) {
    val containerColor = MaterialTheme.colorScheme.primaryContainer
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    val blobPrimary = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    val blobSecondary = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f)
    val dotColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f)
    val boardFrame = MaterialTheme.colorScheme.surface
    val boardCell = MaterialTheme.colorScheme.surfaceVariant
    val boardGridLine = MaterialTheme.colorScheme.outlineVariant
    val rackWood = Color(0xFFB67642)
    val rackLip = Color(0xFF8C5328)
    val tileBg = BoardPalette.tileFaceColor(TileTheme.CLASSIC_IVORY)
    val tileFg = BoardPalette.tileTextColor(TileTheme.CLASSIC_IVORY)
    val tileBorder = BoardPalette.tileBorderColor(TileTheme.CLASSIC_IVORY)

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .height(176.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Flat Corporate Memphis tabletop composition on the right half:
            // soft organic backdrop + miniature crossword board with bonus squares & star + tile rack rail
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Organic Memphis backdrop wave strictly behind the right illustration area
                val blobPath = Path().apply {
                    moveTo(w * 0.57f, -h * 0.08f)
                    cubicTo(
                        w * 0.49f, h * 0.30f,
                        w * 0.53f, h * 0.84f,
                        w * 0.74f, h * 1.08f
                    )
                    lineTo(w * 1.06f, h * 1.08f)
                    lineTo(w * 1.06f, -h * 0.08f)
                    close()
                }
                drawPath(path = blobPath, color = blobPrimary)

                drawCircle(
                    color = blobSecondary,
                    radius = h * 0.30f,
                    center = Offset(w * 0.94f, h * 0.15f)
                )

                // Flat isometric-tilted 4x4 crossword board behind the foreground rack
                val boardSize = h * 0.68f
                val boardLeft = w - boardSize - 18.dp.toPx()
                val boardTop = h * 0.09f
                rotate(degrees = -5f, pivot = Offset(boardLeft + boardSize / 2f, boardTop + boardSize / 2f)) {
                    drawMiniCrosswordBoard(
                        topLeft = Offset(boardLeft, boardTop),
                        boardSize = boardSize,
                        gridCount = 4,
                        frameColor = boardFrame,
                        cellColor = boardCell,
                        gridLineColor = boardGridLine,
                        bonusCells = mapOf(
                            (0 to 0) to BoardPalette.TripleWordBg,
                            (3 to 0) to BoardPalette.DoubleLetterBg,
                            (1 to 1) to BoardPalette.DoubleWordBg,
                            (2 to 2) to BoardPalette.StartZoneBorder,
                            (0 to 3) to BoardPalette.TripleLetterBg,
                            (3 to 3) to BoardPalette.DoubleWordBg
                        ),
                        starCell = 2 to 2
                    )
                }

                // Subtle Memphis dot accents beside the board
                val startX = w * 0.56f
                val startY = h * 0.18f
                val spacing = 9.dp.toPx()
                for (row in 0..1) {
                    for (col in 0..2) {
                        drawCircle(
                            color = dotColor,
                            radius = 2.dp.toPx(),
                            center = Offset(startX + col * spacing, startY + row * spacing)
                        )
                    }
                }
            }

            // Foreground layout: crisp text on the left, board tiles + wooden tile rack on the right
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = tr(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = tr(R.string.auth_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor.copy(alpha = 0.86f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(12.dp))

                // Concrete crossword tiles overlapping the board + beveled wooden tile rack below
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Intersecting board word cluster
                    Column(
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            MemphisMiniTile("W", 4, tileBg, tileFg, tileBorder, sizeDp = 28)
                            MemphisMiniTile("O", 1, tileBg, tileFg, tileBorder, sizeDp = 28)
                            MemphisMiniTile("R", 1, tileBg, tileFg, tileBorder, sizeDp = 28)
                            MemphisMiniTile("D", 2, tileBg, tileFg, tileBorder, sizeDp = 28)
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MemphisMiniTile("I", 1, tileBg, tileFg, tileBorder, sizeDp = 28)
                            Surface(
                                color = BoardPalette.DoubleWordBg,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        "2W",
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                            Surface(
                                color = BoardPalette.TripleLetterBg,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        "3L",
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    // Flat Corporate Memphis Wooden Tile Rack holding P-L-A-Y tiles
                    MemphisTileRack(
                        tiles = listOf("P" to 3, "L" to 1, "A" to 1, "Y" to 4),
                        faceColor = tileBg,
                        textColor = tileFg,
                        borderColor = tileBorder,
                        rackColor = rackWood,
                        rackLipColor = rackLip,
                        tileSizeDp = 26
                    )
                }
            }
        }
    }
}

/**
 * Clean, high-contrast Corporate Memphis hero header for the Home Quick Play card.
 * Features a miniature crossword board corner behind a wooden tile rack holding themed PLAY tiles.
 */
@Composable
internal fun HomeCorporateMemphisBanner(
    displayName: String,
    activeRulesetName: String,
    tileTheme: TileTheme,
    modifier: Modifier = Modifier
) {
    val containerColor = MaterialTheme.colorScheme.primaryContainer
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    val blobPrimary = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
    val blobSecondary = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f)
    val boardFrame = MaterialTheme.colorScheme.surface
    val boardCell = MaterialTheme.colorScheme.surfaceVariant
    val boardGridLine = MaterialTheme.colorScheme.outlineVariant
    val rackWood = Color(0xFFB67642)
    val rackLip = Color(0xFF8C5328)
    val emblemFace = BoardPalette.tileFaceColor(tileTheme)
    val emblemText = BoardPalette.tileTextColor(tileTheme)
    val emblemBorder = BoardPalette.tileBorderColor(tileTheme)

    Surface(
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .height(114.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Right-side Corporate Memphis backdrop + mini crossword board grid behind the rack
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                val rightWave = Path().apply {
                    moveTo(w * 0.62f, 0f)
                    cubicTo(
                        w * 0.53f, h * 0.38f,
                        w * 0.58f, h * 0.80f,
                        w * 0.72f, h
                    )
                    lineTo(w, h)
                    lineTo(w, 0f)
                    close()
                }
                drawPath(path = rightWave, color = blobPrimary)

                drawCircle(
                    color = blobSecondary,
                    radius = h * 0.34f,
                    center = Offset(w * 0.95f, h * 0.10f)
                )

                // Crisp 3x3 crossword board corner peeking behind the tile rack
                val boardSize = h * 0.74f
                val boardLeft = w - boardSize - 24.dp.toPx()
                val boardTop = 6.dp.toPx()
                rotate(degrees = 4f, pivot = Offset(boardLeft + boardSize / 2f, boardTop + boardSize / 2f)) {
                    drawMiniCrosswordBoard(
                        topLeft = Offset(boardLeft, boardTop),
                        boardSize = boardSize,
                        gridCount = 3,
                        frameColor = boardFrame,
                        cellColor = boardCell,
                        gridLineColor = boardGridLine,
                        bonusCells = mapOf(
                            (0 to 0) to BoardPalette.TripleWordBg,
                            (2 to 0) to BoardPalette.DoubleLetterBg,
                            (1 to 1) to BoardPalette.StartZoneBorder,
                            (0 to 2) to BoardPalette.DoubleWordBg
                        ),
                        starCell = 1 to 1
                    )
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = tr(R.string.home_welcome, displayName),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = tr(R.string.home_rules_prefix, activeRulesetName),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = contentColor.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                // Flat wooden tile rack cradling the themed PLAY tiles
                MemphisTileRack(
                    tiles = listOf("P" to 3, "L" to 1, "A" to 1, "Y" to 4),
                    faceColor = emblemFace,
                    textColor = emblemText,
                    borderColor = emblemBorder,
                    rackColor = rackWood,
                    rackLipColor = rackLip,
                    tileSizeDp = 27
                )
            }
        }
    }
}

/**
 * 3-step Corporate Memphis board-game illustrations for the first-launch Onboarding dialog.
 * - Step 0: Multilingual tiles on a wooden rack beside a mini crossword board.
 * - Step 1: Zoomed high-contrast board cells with a 2W bonus square, oversized Q-10 tile, and cursor ring.
 * - Step 2: Crossword board with star center, tile rack below, dashed placement arc, and +24 score badge.
 */
@Composable
internal fun OnboardingCorporateMemphisHero(
    step: Int,
    tileTheme: TileTheme = TileTheme.CLASSIC_IVORY,
    modifier: Modifier = Modifier
) {
    val containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    val blobPrimary = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val blobTertiary = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.20f)
    val boardFrame = MaterialTheme.colorScheme.surface
    val boardCell = MaterialTheme.colorScheme.surfaceVariant
    val boardGridLine = MaterialTheme.colorScheme.outlineVariant
    val accentStroke = MaterialTheme.colorScheme.primary
    val tileFace = BoardPalette.tileFaceColor(tileTheme)
    val tileText = BoardPalette.tileTextColor(tileTheme)
    val tileBorder = BoardPalette.tileBorderColor(tileTheme)
    val rackWood = Color(0xFFB67642)
    val rackLip = Color(0xFF8C5328)

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .height(112.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawCircle(
                    color = blobPrimary,
                    radius = h * 0.65f,
                    center = Offset(w * 0.16f, h * 0.20f)
                )
                drawCircle(
                    color = blobTertiary,
                    radius = h * 0.55f,
                    center = Offset(w * 0.88f, h * 0.85f)
                )

                when (step) {
                    0 -> {
                        // Mini 3x3 crossword board resting on the left behind the multilingual tile rack
                        val bSize = h * 0.72f
                        rotate(degrees = -6f, pivot = Offset(18.dp.toPx() + bSize / 2f, h * 0.5f)) {
                            drawMiniCrosswordBoard(
                                topLeft = Offset(18.dp.toPx(), h * 0.14f),
                                boardSize = bSize,
                                gridCount = 3,
                                frameColor = boardFrame,
                                cellColor = boardCell,
                                gridLineColor = boardGridLine,
                                bonusCells = mapOf(
                                    (0 to 0) to BoardPalette.TripleWordBg,
                                    (1 to 1) to BoardPalette.StartZoneBorder,
                                    (2 to 2) to BoardPalette.DoubleLetterBg
                                ),
                                starCell = 1 to 1
                            )
                        }
                    }

                    1 -> {
                        // Magnified 3x2 board strip centered for crisp readability showcase
                        val bSize = h * 0.78f
                        drawMiniCrosswordBoard(
                            topLeft = Offset((w - bSize * 1.4f) / 2f, h * 0.11f),
                            boardSize = bSize,
                            gridCount = 3,
                            frameColor = boardFrame,
                            cellColor = boardCell,
                            gridLineColor = boardGridLine,
                            bonusCells = mapOf(
                                (0 to 0) to BoardPalette.DoubleWordBg,
                                (2 to 0) to BoardPalette.TripleLetterBg,
                                (1 to 1) to BoardPalette.StartZoneBorder
                            ),
                            starCell = 1 to 1
                        )
                    }

                    else -> {
                        // Mini board on left + dashed trajectory arc from rack to board
                        val bSize = h * 0.76f
                        val bx = 18.dp.toPx()
                        val by = h * 0.12f
                        drawMiniCrosswordBoard(
                            topLeft = Offset(bx, by),
                            boardSize = bSize,
                            gridCount = 3,
                            frameColor = boardFrame,
                            cellColor = boardCell,
                            gridLineColor = boardGridLine,
                            bonusCells = mapOf(
                                (0 to 0) to BoardPalette.TripleWordBg,
                                (1 to 1) to BoardPalette.StartZoneBorder,
                                (2 to 1) to BoardPalette.DoubleWordBg
                            ),
                            starCell = 1 to 1
                        )
                        // Dotted drag-and-drop arc from the tile rack to the board
                        val arc = Path().apply {
                            moveTo(w * 0.62f, h * 0.68f)
                            quadraticTo(w * 0.50f, h * 0.16f, bx + bSize * 0.86f, by + bSize * 0.45f)
                        }
                        drawPath(
                            path = arc,
                            color = accentStroke,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                        )
                    }
                }
            }

            when (step) {
                0 -> {
                    // Multilingual tiles resting on a flat wooden rack
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = 14.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        MemphisTileRack(
                            tiles = listOf("A" to 1, "Ñ" to 8, "É" to 2, "Ω" to 5),
                            faceColor = tileFace,
                            textColor = tileText,
                            borderColor = tileBorder,
                            rackColor = rackWood,
                            rackLipColor = rackLip,
                            tileSizeDp = 31
                        )
                    }
                }

                1 -> {
                    // High-contrast oversized tile next to a 2W bonus cell and active cursor square
                    Row(
                        modifier = Modifier.align(Alignment.Center).clearAndSetSemantics { },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = BoardPalette.DoubleWordBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.7f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("2W", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                            }
                        }
                        MemphisMiniTile("Q", 10, tileFace, tileText, tileBorder, sizeDp = 48)
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    "→",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 22.sp
                                )
                            }
                        }
                    }
                }

                else -> {
                    // Tile rack on the right + cheerful +24 score pill above
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 14.dp)
                            .clearAndSetSemantics { },
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "+24",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                        MemphisTileRack(
                            tiles = listOf("W" to 4, "I" to 1, "N" to 1),
                            faceColor = tileFace,
                            textColor = tileText,
                            borderColor = tileBorder,
                            rackColor = rackWood,
                            rackLipColor = rackLip,
                            tileSizeDp = 29
                        )
                    }
                }
            }
        }
    }
}

/**
 * Friendly Corporate Memphis empty-state illustration featuring a clean 5x5 crossword board with
 * bonus squares & center star above a wooden tile rack holding letter tiles.
 */
@Composable
internal fun EmptyStateBoardIllustration(
    message: String,
    compact: Boolean = false,
    tileTheme: TileTheme = TileTheme.CLASSIC_IVORY,
    modifier: Modifier = Modifier
) {
    val blobPrimary = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    val blobAccent = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
    val boardFrame = MaterialTheme.colorScheme.surface
    val boardCell = MaterialTheme.colorScheme.surfaceVariant
    val boardGridLine = MaterialTheme.colorScheme.outlineVariant
    val tileFace = BoardPalette.tileFaceColor(tileTheme)
    val tileText = BoardPalette.tileTextColor(tileTheme)
    val tileBorder = BoardPalette.tileBorderColor(tileTheme)
    val rackWood = Color(0xFFB67642)
    val rackLip = Color(0xFF8C5328)
    val artHeight: Dp = if (compact) 118.dp else 156.dp
    val tileSize = if (compact) 25 else 30

    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)
    ) {
        Box(
            modifier = Modifier
                .width(if (compact) 180.dp else 220.dp)
                .height(artHeight),
            contentAlignment = Alignment.BottomCenter
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Soft Corporate Memphis halo behind the board
                drawCircle(
                    color = blobPrimary,
                    radius = h * 0.44f,
                    center = Offset(w * 0.45f, h * 0.44f)
                )
                drawCircle(
                    color = blobAccent,
                    radius = h * 0.26f,
                    center = Offset(w * 0.78f, h * 0.30f)
                )

                // Clean 5x5 miniature crossword board centered above the rack
                val bSize = h * 0.68f
                val bx = (w - bSize) / 2f
                val by = h * 0.04f
                rotate(degrees = -3f, pivot = Offset(bx + bSize / 2f, by + bSize / 2f)) {
                    drawMiniCrosswordBoard(
                        topLeft = Offset(bx, by),
                        boardSize = bSize,
                        gridCount = 5,
                        frameColor = boardFrame,
                        cellColor = boardCell,
                        gridLineColor = boardGridLine,
                        bonusCells = mapOf(
                            (0 to 0) to BoardPalette.TripleWordBg,
                            (4 to 0) to BoardPalette.TripleWordBg,
                            (0 to 4) to BoardPalette.TripleWordBg,
                            (4 to 4) to BoardPalette.TripleWordBg,
                            (1 to 1) to BoardPalette.DoubleWordBg,
                            (3 to 1) to BoardPalette.DoubleWordBg,
                            (1 to 3) to BoardPalette.DoubleWordBg,
                            (3 to 3) to BoardPalette.DoubleWordBg,
                            (2 to 0) to BoardPalette.DoubleLetterBg,
                            (0 to 2) to BoardPalette.DoubleLetterBg,
                            (4 to 2) to BoardPalette.DoubleLetterBg,
                            (2 to 4) to BoardPalette.DoubleLetterBg,
                            (2 to 2) to BoardPalette.StartZoneBorder
                        ),
                        starCell = 2 to 2
                    )
                }
            }

            // Wooden tile rack seated in the foreground below the board
            MemphisTileRack(
                tiles = listOf("P" to 3, "L" to 1, "A" to 1, "Y" to 4),
                faceColor = tileFace,
                textColor = tileText,
                borderColor = tileBorder,
                rackColor = rackWood,
                rackLipColor = rackLip,
                tileSizeDp = tileSize,
                modifier = Modifier.offset(y = (-2).dp)
            )
        }

        Text(
            text = message,
            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Draws a flat Corporate Memphis miniature crossword board with outer bezel, grid cells,
 * colored bonus squares, and an optional center star emblem.
 */
private fun DrawScope.drawMiniCrosswordBoard(
    topLeft: Offset,
    boardSize: Float,
    gridCount: Int,
    frameColor: Color,
    cellColor: Color,
    gridLineColor: Color,
    bonusCells: Map<Pair<Int, Int>, Color>,
    starCell: Pair<Int, Int>? = null
) {
    val framePad = boardSize * 0.06f
    val innerSize = boardSize - framePad * 2f
    val cellGap = (innerSize * 0.03f).coerceAtLeast(1.5f)
    val cellSize = (innerSize - cellGap * (gridCount - 1)) / gridCount

    // Subtle flat offset shadow
    drawRoundRect(
        color = Color.Black.copy(alpha = 0.10f),
        topLeft = Offset(topLeft.x + 3.dp.toPx(), topLeft.y + 4.dp.toPx()),
        size = Size(boardSize, boardSize),
        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
    )

    // Board outer bezel
    drawRoundRect(
        color = frameColor,
        topLeft = topLeft,
        size = Size(boardSize, boardSize),
        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
    )
    drawRoundRect(
        color = gridLineColor,
        topLeft = topLeft,
        size = Size(boardSize, boardSize),
        cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
        style = Stroke(width = 1.2.dp.toPx())
    )

    val startX = topLeft.x + framePad
    val startY = topLeft.y + framePad
    val cellCorner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

    for (row in 0 until gridCount) {
        for (col in 0 until gridCount) {
            val cx = startX + col * (cellSize + cellGap)
            val cy = startY + row * (cellSize + cellGap)
            val color = bonusCells[col to row] ?: cellColor
            drawRoundRect(
                color = color,
                topLeft = Offset(cx, cy),
                size = Size(cellSize, cellSize),
                cornerRadius = cellCorner
            )
            if (starCell == (col to row)) {
                drawCenterStar(
                    center = Offset(cx + cellSize / 2f, cy + cellSize / 2f),
                    outerRadius = cellSize * 0.34f,
                    color = Color.White
                )
            }
        }
    }
}

private fun DrawScope.drawCenterStar(center: Offset, outerRadius: Float, color: Color) {
    val innerRadius = outerRadius * 0.45f
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerRadius else innerRadius
        val angleRad = Math.toRadians((i * 36.0) - 90.0)
        val x = center.x + (r * kotlin.math.cos(angleRad)).toFloat()
        val y = center.y + (r * kotlin.math.sin(angleRad)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path = path, color = color)
}

/**
 * Flat Corporate Memphis wooden tile rack holding letter tiles with a front beveled lip.
 */
@Composable
private fun MemphisTileRack(
    tiles: List<Pair<String, Int>>,
    faceColor: Color,
    textColor: Color,
    borderColor: Color,
    rackColor: Color,
    rackLipColor: Color,
    tileSizeDp: Int = 28,
    modifier: Modifier = Modifier
) {
    Column(
        // Decorative: screen readers skip the tile letters and point values.
        modifier = modifier.clearAndSetSemantics { },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            for ((sym, pts) in tiles) {
                MemphisMiniTile(
                    symbol = sym,
                    points = pts,
                    faceColor = faceColor,
                    textColor = textColor,
                    borderColor = borderColor,
                    sizeDp = tileSizeDp
                )
            }
        }
        // Wooden rack base shelf & beveled front lip right under the tiles
        val rackWidthDp = (tiles.size * tileSizeDp) + ((tiles.size - 1).coerceAtLeast(0) * 3) + 18
        Surface(
            color = rackColor,
            shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp, bottomStart = 6.dp, bottomEnd = 6.dp),
            border = BorderStroke(1.dp, rackLipColor),
            shadowElevation = 2.dp,
            modifier = Modifier
                .offset(y = (-2).dp)
                .width(rackWidthDp.dp)
                .height(9.dp)
        ) {
            Box(Modifier.fillMaxSize()) {
                Surface(
                    color = rackLipColor.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                ) {}
            }
        }
    }
}

@Composable
private fun MemphisMiniTile(
    symbol: String,
    points: Int,
    faceColor: Color,
    textColor: Color,
    borderColor: Color,
    sizeDp: Int = 34
) {
    Surface(
        color = faceColor,
        shape = RoundedCornerShape(7.dp),
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.size(sizeDp.dp).clearAndSetSemantics { }
    ) {
        Box(Modifier.fillMaxSize()) {
            Text(
                text = symbol,
                color = textColor,
                fontWeight = FontWeight.ExtraBold,
                fontSize = when {
                    sizeDp >= 44 -> 20.sp
                    sizeDp >= 32 -> 15.sp
                    else -> 12.sp
                },
                modifier = Modifier.align(Alignment.Center)
            )
            Text(
                text = points.toString(),
                color = textColor,
                fontWeight = FontWeight.Bold,
                fontSize = when {
                    sizeDp >= 44 -> 10.sp
                    sizeDp >= 32 -> 8.sp
                    else -> 7.sp
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 2.5.dp, bottom = 0.5.dp)
            )
        }
    }
}
