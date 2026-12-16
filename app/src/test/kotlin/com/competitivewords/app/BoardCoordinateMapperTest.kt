package com.competitivewords.app

import com.competitivewords.app.ui.BoardCoordinateMapper
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.StartZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BoardCoordinateMapperTest {

    private fun testBoard(w: Int, h: Int, topology: BoardTopology): Board = Board(
        width = w,
        height = h,
        topology = topology,
        startZone = StartZone.forDimensions(w, h),
        bonusSquares = emptyMap()
    )

    @Test
    fun mapsCenterAndCornersAccuratelyOnFlatBoard() {
        val board = testBoard(15, 15, BoardTopology(false, false))
        assertEquals(Coord(0, 0), BoardCoordinateMapper.coordAtCanvasPoint(board, 750f, 750f, 1f, 0f, 0f, 25f, 25f))
        assertEquals(Coord(7, 7), BoardCoordinateMapper.coordAtCanvasPoint(board, 750f, 750f, 1f, 0f, 0f, 375f, 375f))
        assertEquals(Coord(14, 14), BoardCoordinateMapper.coordAtCanvasPoint(board, 750f, 750f, 1f, 0f, 0f, 725f, 725f))
        assertNull(BoardCoordinateMapper.coordAtCanvasPoint(board, 750f, 750f, 1f, 0f, 0f, -10f, 25f))
    }

    @Test
    fun mapsZoomedAndPannedCoordinatesAccurately() {
        val board = testBoard(15, 15, BoardTopology(false, false))
        assertEquals(
            Coord(7, 7),
            BoardCoordinateMapper.coordAtCanvasPoint(board, 750f, 750f, 2f, 100f, 0f, 475f, 375f)
        )
    }

    @Test
    fun mapsTorusGhostMarginToWrappedSquare() {
        val board = testBoard(10, 10, BoardTopology(wrapHorizontal = true, wrapVertical = true))
        assertEquals(
            Coord(9, 0),
            BoardCoordinateMapper.coordAtCanvasPoint(board, 600f, 600f, 1f, 0f, 0f, 25f, 75f)
        )
    }

    @Test
    fun rejectsTorusTapsBeyondTheGhostStrips() {
        val board = testBoard(10, 10, BoardTopology(wrapHorizontal = true, wrapVertical = true))
        // At 2x, panned 400px right, the board starts at x=100, so x=25 is left of the ghost strip.
        assertNull(BoardCoordinateMapper.coordAtCanvasPoint(board, 600f, 600f, 2f, 400f, 0f, 25f, 300f))
        // Panned 120px down, the bottom ghost strip ends at y=720.
        assertNull(BoardCoordinateMapper.coordAtCanvasPoint(board, 600f, 600f, 1f, 0f, 120f, 300f, 730f))
        // The ghost strip itself still wraps.
        assertEquals(Coord(9, 0), BoardCoordinateMapper.coordAtCanvasPoint(board, 600f, 600f, 1f, 0f, 0f, 25f, 75f))
    }

    @Test
    fun zoomPreservesSelectedCursorScreenPosition() {
        val board = testBoard(15, 15, BoardTopology(false, false))
        val targets = listOf(Coord(14, 0), Coord(11, 4), Coord(0, 14), Coord(7, 7))
        for (anchor in targets) {
            val before = BoardCoordinateMapper.squareCenterOnCanvas(board, 750f, 750f, 1.0f, 0f, 0f, anchor)
            assertNotNull(before)
            val (panX2, panY2) = BoardCoordinateMapper.panPreservingCoordOnZoom(
                board = board,
                canvasWidth = 750f,
                canvasHeight = 750f,
                oldScale = 1.0f,
                newScale = 2.4f,
                oldPanX = 0f,
                oldPanY = 0f,
                anchorCoord = anchor
            )
            val afterZoomIn = BoardCoordinateMapper.squareCenterOnCanvas(board, 750f, 750f, 2.4f, panX2, panY2, anchor)
            assertNotNull(afterZoomIn)
            assertEquals("Anchor $anchor X must remain locked on screen", before!!.first, afterZoomIn!!.first, 0.5f)
            assertEquals("Anchor $anchor Y must remain locked on screen", before.second, afterZoomIn.second, 0.5f)

            // Zooming back out partway also keeps the cursor pinned
            val (panX3, panY3) = BoardCoordinateMapper.panPreservingCoordOnZoom(
                board = board,
                canvasWidth = 750f,
                canvasHeight = 750f,
                oldScale = 2.4f,
                newScale = 1.5f,
                oldPanX = panX2,
                oldPanY = panY2,
                anchorCoord = anchor
            )
            val afterZoomOut = BoardCoordinateMapper.squareCenterOnCanvas(board, 750f, 750f, 1.5f, panX3, panY3, anchor)
            assertNotNull(afterZoomOut)
            assertEquals("Anchor $anchor X must stay locked when zooming out", before.first, afterZoomOut!!.first, 0.5f)
            assertEquals("Anchor $anchor Y must stay locked when zooming out", before.second, afterZoomOut.second, 0.5f)
        }
    }
}
