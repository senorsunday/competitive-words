package com.competitivewords.app.ui

import androidx.compose.ui.geometry.Offset
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.RackSorter
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.Tile

/**
 * Shared board zoom/pan, cursor stepping, and rack ordering helpers used by both
 * [MatchScreen] and [GrowingBoardScreen] so tile placement and board navigation
 * behave consistently across all game modes.
 */
object SharedBoardControls {

    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 8f
    const val ZOOM_STEP_FACTOR = 1.25f

    data class BoardViewportTransform(
        val scale: Float,
        val pan: Offset
    )

    fun applyPinchTransform(
        currentScale: Float,
        currentPan: Offset,
        zoomFactor: Float,
        panDelta: Offset,
        minScale: Float = MIN_ZOOM,
        maxScale: Float = MAX_ZOOM
    ): BoardViewportTransform {
        val nextScale = (currentScale * zoomFactor).coerceIn(minScale, maxScale)
        val nextPan = if (nextScale <= minScale + 0.01f) Offset.Zero else currentPan + panDelta
        return BoardViewportTransform(nextScale, nextPan)
    }

    fun zoomIn(
        currentScale: Float,
        currentPan: Offset,
        minScale: Float = MIN_ZOOM,
        maxScale: Float = MAX_ZOOM
    ): BoardViewportTransform {
        val nextScale = (currentScale * ZOOM_STEP_FACTOR).coerceIn(minScale, maxScale)
        return BoardViewportTransform(nextScale, currentPan)
    }

    fun zoomOut(
        currentScale: Float,
        currentPan: Offset,
        minScale: Float = MIN_ZOOM,
        maxScale: Float = MAX_ZOOM
    ): BoardViewportTransform {
        val nextScale = (currentScale / ZOOM_STEP_FACTOR).coerceIn(minScale, maxScale)
        val nextPan = if (nextScale <= minScale + 0.01f) Offset.Zero else currentPan
        return BoardViewportTransform(nextScale, nextPan)
    }

    /**
     * Walks along [axis] in direction [stepDir] starting at [from] to find the first open,
     * unblocked square that does not already hold a board or draft tile.
     */
    fun findNextPlaceableCoord(
        board: Board,
        draftCoords: Set<Coord>,
        from: Coord,
        axis: Axis,
        stepDir: Int = 1
    ): Coord? {
        var target: Coord? = from
        var steps = 0
        val maxSteps = board.width + board.height
        while (target != null && steps < maxSteps) {
            if (board.tileAt(target) == null && !board.isBlocked(target) && target !in draftCoords) {
                return target
            }
            val nx = if (axis == Axis.HORIZONTAL) target.x + stepDir else target.x
            val ny = if (axis == Axis.VERTICAL) target.y + stepDir else target.y
            target = board.topology.normalize(nx, ny, board.width, board.height)
            steps++
        }
        return null
    }

    /**
     * Advances strictly past [start] along [axis]/[stepDir] to the next open, unblocked square,
     * returning `null` if the edge is reached without an open square.
     */
    fun advanceCursorPast(
        board: Board,
        draftCoords: Set<Coord>,
        start: Coord,
        axis: Axis,
        stepDir: Int = 1
    ): Coord? {
        var cur: Coord = start
        var steps = 0
        val maxSteps = board.width + board.height
        while (steps < maxSteps) {
            val nx = if (axis == Axis.HORIZONTAL) cur.x + stepDir else cur.x
            val ny = if (axis == Axis.VERTICAL) cur.y + stepDir else cur.y
            val candidate = board.topology.normalize(nx, ny, board.width, board.height) ?: return null
            if (board.tileAt(candidate) == null && !board.isBlocked(candidate) && candidate !in draftCoords) {
                return candidate
            }
            cur = candidate
            steps++
        }
        return null
    }

    /**
     * Preserves a custom tile-id ordering over [rack], appending any newly drawn tiles at the end.
     * When a deterministic [sortMode] (`ALPHABETICAL`, `HIGH_POINTS`, or `VOWELS_FIRST`) is active,
     * returns [rack] sorted according to [sortMode] so newly drawn and returned tiles always slot
     * into the chosen order.
     */
    fun applyRackOrder(
        rack: List<Tile>,
        orderIds: List<Int>,
        sortMode: RackSortMode = RackSortMode.SHUFFLE
    ): List<Tile> {
        if (sortMode.isDeterministic) return RackSorter.sortIfAuto(rack, sortMode)
        if (orderIds.isEmpty()) return rack
        val byId = rack.associateBy { it.id }
        val ordered = orderIds.mapNotNull { byId[it] }
        val orderSet = orderIds.toHashSet()
        val extras = rack.filterNot { it.id in orderSet }
        return ordered + extras
    }

    /**
     * Sorts [rack] using the shared core [RackSorter] implementation.
     */
    fun sortRackTiles(rack: List<Tile>, mode: RackSortMode): List<Tile> = RackSorter.sort(rack, mode)
}
