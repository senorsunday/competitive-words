package com.competitivewords.app.ui

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import kotlin.math.floor

/**
 * Pure coordinate & zoom math shared by board tap hit-testing, drag-and-drop target resolution,
 * and cursor-anchored zoom so zooming keeps the selected square locked in place on screen.
 */
object BoardCoordinateMapper {

    fun coordAtCanvasPoint(
        board: Board,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        panX: Float,
        panY: Float,
        pointX: Float,
        pointY: Float
    ): Coord? {
        if (canvasWidth <= 0f || canvasHeight <= 0f || scale <= 0f) return null
        val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
        val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
        val totalCols = board.width + ghostMarginX * 2
        val totalRows = board.height + ghostMarginY * 2
        val baseCell = minOf(canvasWidth / totalCols, canvasHeight / totalRows)
        val cell = baseCell * scale
        if (cell <= 0f) return null
        val originX = (canvasWidth - cell * totalCols) / 2f + panX
        val originY = (canvasHeight - cell * totalRows) / 2f + panY
        val gx = floor((pointX - originX) / cell).toInt() - ghostMarginX
        val gy = floor((pointY - originY) / cell).toInt() - ghostMarginY
        // Only the board and its one-cell ghost strips are drawn; anything beyond is empty canvas.
        if (gx < -ghostMarginX || gx >= board.width + ghostMarginX) return null
        if (gy < -ghostMarginY || gy >= board.height + ghostMarginY) return null
        return board.topology.normalize(gx, gy, board.width, board.height)
    }

    /**
     * Returns the canvas pixel center (x, y) of [coord] at the given [scale] and pan.
     */
    fun squareCenterOnCanvas(
        board: Board,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        panX: Float,
        panY: Float,
        coord: Coord
    ): Pair<Float, Float>? {
        if (canvasWidth <= 0f || canvasHeight <= 0f || scale <= 0f) return null
        val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
        val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
        val totalCols = board.width + ghostMarginX * 2
        val totalRows = board.height + ghostMarginY * 2
        val baseCell = minOf(canvasWidth / totalCols, canvasHeight / totalRows)
        val cell = baseCell * scale
        val originX = (canvasWidth - cell * totalCols) / 2f + panX
        val originY = (canvasHeight - cell * totalRows) / 2f + panY
        val cx = originX + (coord.x + ghostMarginX + 0.5f) * cell
        val cy = originY + (coord.y + ghostMarginY + 0.5f) * cell
        return cx to cy
    }

    /**
     * Computes the new (panX, panY) when zooming from [oldScale] to [newScale] so that
     * [anchorCoord] (typically the selected cursor) stays at the exact same pixel position on screen.
     */
    fun panPreservingCoordOnZoom(
        board: Board,
        canvasWidth: Float,
        canvasHeight: Float,
        oldScale: Float,
        newScale: Float,
        oldPanX: Float,
        oldPanY: Float,
        anchorCoord: Coord?
    ): Pair<Float, Float> {
        if (newScale <= 1.02f || canvasWidth <= 0f || canvasHeight <= 0f) return 0f to 0f
        if (anchorCoord == null) {
            return clampPan(board, canvasWidth, canvasHeight, newScale, oldPanX, oldPanY)
        }
        val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
        val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
        val totalCols = board.width + ghostMarginX * 2
        val totalRows = board.height + ghostMarginY * 2
        val baseCell = minOf(canvasWidth / totalCols, canvasHeight / totalRows)

        val u = (anchorCoord.x + ghostMarginX + 0.5f) - totalCols / 2f
        val v = (anchorCoord.y + ghostMarginY + 0.5f) - totalRows / 2f
        val deltaScale = newScale - oldScale
        val rawPanX = oldPanX - u * baseCell * deltaScale
        val rawPanY = oldPanY - v * baseCell * deltaScale
        return clampPan(board, canvasWidth, canvasHeight, newScale, rawPanX, rawPanY)
    }

    fun clampPan(
        board: Board,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        if (scale <= 1.02f || canvasWidth <= 0f || canvasHeight <= 0f) return 0f to 0f
        val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
        val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
        val totalCols = board.width + ghostMarginX * 2
        val totalRows = board.height + ghostMarginY * 2
        val baseCell = minOf(canvasWidth / totalCols, canvasHeight / totalRows)
        val boardW = baseCell * totalCols
        val boardH = baseCell * totalRows
        // Allow enough pan so even corner squares (0,0) / (W-1,H-1) can stay pinned when zoomed in
        val maxPanX = boardW * (scale - 1f) * 0.55f + baseCell * 0.75f
        val maxPanY = boardH * (scale - 1f) * 0.55f + baseCell * 0.75f
        return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
    }

    /**
     * Computes clamped (panX, panY) to center [coord] in the canvas at [scale].
     * Used by double-tap-to-zoom and Smart Focus on the last opponent play.
     */
    fun panCenteringCoord(
        board: Board,
        canvasWidth: Float,
        canvasHeight: Float,
        scale: Float,
        coord: Coord
    ): Pair<Float, Float> {
        if (scale <= 1.02f || canvasWidth <= 0f || canvasHeight <= 0f) return 0f to 0f
        val ghostMarginX = if (board.topology.wrapHorizontal) 1 else 0
        val ghostMarginY = if (board.topology.wrapVertical) 1 else 0
        val totalCols = board.width + ghostMarginX * 2
        val totalRows = board.height + ghostMarginY * 2
        val baseCell = minOf(canvasWidth / totalCols, canvasHeight / totalRows)
        val u = (coord.x + ghostMarginX + 0.5f) - totalCols / 2f
        val v = (coord.y + ghostMarginY + 0.5f) - totalRows / 2f
        return clampPan(
            board = board,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            scale = scale,
            panX = -u * baseCell * scale,
            panY = -v * baseCell * scale
        )
    }
}
