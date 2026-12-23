package com.masterclock.app.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The numbers in an imported note that a canvas or a grid is laid out from. A drawing is sized from
 * its points, its pen and the canvas it says it was drawn on; a board from its list of squares. One
 * that is not a number, or is one no screen has, is what closes the app as the note is opened.
 */
class ImportedNoteGeometryTest {

    @get:Rule val folder = TemporaryFolder()

    private fun kept(note: NotebookNote) = sanitizeNote(folder.root, note, freshId = true)

    @Test
    fun `a point is a number, and one a drawing could hold`() {
        val wild = DrawingPath(points = listOf(Float.NaN to Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY to 1e30f, -1e30f to 12f))
        val points = kept(NotebookNote(type = NotebookNoteType.DRAWING, drawingPaths = listOf(wild))).drawingPaths.single().points

        assertEquals(3, points.size)
        assertTrue(points.all { (x, y) -> x.isFinite() && y.isFinite() && kotlin.math.abs(x) <= 200_000f && kotlin.math.abs(y) <= 200_000f })
        assertEquals(12f, points[2].second, 0f)
    }

    @Test
    fun `a pen has a width a pen can have`() {
        fun width(of: Float) = kept(NotebookNote(drawingPaths = listOf(DrawingPath(strokeWidth = of)))).drawingPaths.single().strokeWidth

        assertEquals(0.5f, width(0f), 0f)
        assertEquals(0.5f, width(-40f), 0f)
        assertEquals(200f, width(1e9f), 0f)
        assertEquals(5f, width(Float.NaN), 0f)
        assertEquals(5f, width(Float.POSITIVE_INFINITY), 0f)
        assertEquals(12f, width(12f), 0f)
    }

    @Test
    fun `a canvas of no size a screen has is no size at all`() {
        fun size(width: Float, height: Float) = kept(NotebookNote(drawingWidth = width, drawingHeight = height)).let { it.drawingWidth to it.drawingHeight }

        assertEquals(1080f to 1920f, size(1080f, 1920f))
        assertEquals(0f to 0f, size(-1f, Float.NaN))
        assertEquals(0f to 0f, size(Float.POSITIVE_INFINITY, 1e9f))
    }

    @Test
    fun `strokes and points are counted`() {
        val many = NotebookNote(drawingPaths = List(MAX_DRAWING_PATHS + 50) { DrawingPath(points = List(3) { 1f to 1f }) })
        assertEquals(MAX_DRAWING_PATHS, kept(many).drawingPaths.size)

        val long = NotebookNote(drawingPaths = listOf(DrawingPath(points = List(MAX_DRAWING_POINTS + 50) { 1f to 1f })))
        assertEquals(MAX_DRAWING_POINTS, kept(long).drawingPaths.single().points.size)
    }

    @Test
    fun `a board has as many squares as its variant, whatever the file held`() {
        for (variant in BoardNoteVariant.entries) {
            val short = kept(NotebookNote(type = NotebookNoteType.BOARD, boardVariant = variant, boardPosition = listOf("K")))
            assertEquals(variant.squareCount, short.boardPosition.size)
            assertEquals("K", short.boardPosition[0])

            val long = kept(NotebookNote(type = NotebookNoteType.BOARD, boardVariant = variant, boardPosition = List(5_000) { "q" }))
            assertEquals(variant.squareCount, long.boardPosition.size)
        }
    }
}
