package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Tile
import kotlin.math.roundToInt

/**
 * Unobstructed Drop-Pin floating tile overlay extracted from [MatchScreen] (Issue #44).
 * - Over the board: floats ABOVE the glowing target square with a downward pointer arrow.
 * - Over the rack: floats just above the finger for natural tile rearrangement.
 */
@Composable
internal fun DragTilePinOverlay(
    tile: Tile,
    dragHoverCoord: Coord?,
    dragHoverValid: Boolean,
    rackReorderTargetTileId: Int?,
    dragAimPointInRoot: Offset,
    dragPointerInRoot: Offset,
    rootOriginInRoot: Offset,
    dragGhostDp: Dp,
    dragGhostPx: Float,
    dropPinHeightPx: Float,
    rackDragLiftPx: Float
) {
    val isOverBoard = dragHoverCoord != null
    val isReorderingRack = !isOverBoard && rackReorderTargetTileId != null
    val pinAccent = when {
        isOverBoard && dragHoverValid -> Color(0xFF00C853)
        isOverBoard -> Color(0xFFD50000)
        isReorderingRack -> MaterialTheme.colorScheme.primary
        else -> BoardPalette.CursorOuterRing
    }
    val anchorX = if (isOverBoard) dragAimPointInRoot.x else dragPointerInRoot.x
    val anchorY = if (isOverBoard) {
        dragAimPointInRoot.y - dragGhostPx - dropPinHeightPx
    } else {
        dragPointerInRoot.y - rackDragLiftPx - dragGhostPx / 2f
    }
    val ghostLeft = (anchorX - rootOriginInRoot.x - dragGhostPx / 2f).roundToInt()
    val ghostTop = (anchorY - rootOriginInRoot.y).roundToInt()

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.offset { IntOffset(ghostLeft, ghostTop) }
    ) {
        Surface(
            color = BoardPalette.TileFaceDraft,
            shape = RoundedCornerShape(12.dp),
            shadowElevation = 12.dp,
            border = BorderStroke(3.5.dp, pinAccent),
            modifier = Modifier.size(dragGhostDp)
        ) {
            Box(Modifier.fillMaxSize()) {
                Text(
                    text = if (tile.isBlank) "?" else tile.symbol,
                    color = BoardPalette.TileText,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 24.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
                Text(
                    text = tile.points.toString(),
                    color = BoardPalette.TileText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 5.dp, bottom = 3.dp)
                )
            }
        }
        if (isOverBoard) {
            Surface(
                color = pinAccent,
                shape = RoundedCornerShape(50),
                border = BorderStroke(2.dp, Color.Black),
                modifier = Modifier.size(26.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = AppIcons.ArrowDownward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
