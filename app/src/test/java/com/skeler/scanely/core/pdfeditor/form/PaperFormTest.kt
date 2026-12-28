package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

/** A page of 300 by 200 points drawn at two pixels a point. */
class PaperFormTest {

    private val width = 600
    private val height = 400
    private val pixels = IntArray(width * height) { PAPER }
    private val form = PaperForm(width, height, 2f) { x, y -> pixels[y * width + x] }

    private fun ink(x: IntRange, y: IntRange, step: Int = 1) {
        for (j in y) for (i in x step step) pixels[j * width + i] = INK
    }

    private fun frame(x: IntRange, y: IntRange) {
        ink(x, y.first..y.first + 1)
        ink(x, y.last - 1..y.last)
        ink(x.first..x.first + 1, y)
        ink(x.last - 1..x.last, y)
    }

    /** Strokes the size of letters: 3 px wide, every 8 px. */
    private fun print(x: IntRange, y: IntRange) = x.step(8).forEach { ink(it..it + 2, y) }

    @Test
    fun `a ruled line after its label is written on from where it starts`() {
        print(40..100, 182..199)
        ink(110..500, 199..200)

        val spot = form.spotAt(Offset(120f, 92f))!!
        assertFalse(spot.isSquare)
        assertEquals(55f, spot.box.left, 1f)
        assertEquals(250f, spot.box.right, 1f)
        assertEquals(99.5f, spot.box.bottom, 1f)
    }

    @Test
    fun `a dotted line counts and a scan may lean`() {
        (100..500 step 6).forEach { x -> ink(x..x + 1, 200 + (x - 100) / 100..201 + (x - 100) / 100) }

        val spot = form.spotAt(Offset(150f, 93f))!!
        assertTrue(spot.box.width > 120f)
    }

    @Test
    fun `a label inside its frame is not written over`() {
        frame(100..500, 100..180)
        print(108..200, 108..120)
        val below = form.spotAt(Offset(70f, 80f))!!
        assertTrue("room starts under the label", below.box.top >= 60f)
        assertEquals(51f, below.box.left, 1.5f)

        print(108..200, 158..174)
        val beside = form.spotAt(Offset(200f, 84f))!!
        assertTrue("room starts after the label", beside.box.left >= 99f)
    }

    @Test
    fun `a row of a table is written on above the label of the next row`() {
        frame(100..500, 100..160)
        frame(100..500, 159..220)
        print(108..200, 108..116)
        print(108..200, 165..173)

        val spot = form.spotAt(Offset(80f, 70f))!!
        assertEquals("on its own line", 79.5f, spot.box.bottom, 1f)
        val atTheSide = form.spotAt(Offset(54f, 70f))!!
        assertEquals("beside the frame there is as much room", 79.5f, atTheSide.box.bottom, 1f)
        assertEquals(51f, atTheSide.box.left, 1.5f)
    }

    @Test
    fun `text stands in the middle of a cell and just above a line`() {
        frame(100..500, 100..140)
        val cell = form.spotAt(Offset(120f, 60f))!!
        assertTrue(cell.isCell)
        val inCell = cell.lineOf(12f)
        assertEquals(12f, inCell.sizePt)
        // A capital is 0.72 of the size high; as much room stays above it as below.
        val above = inCell.baselinePt - 12f * 0.72f - cell.box.top
        assertEquals(cell.box.bottom - inCell.baselinePt, above, 0.6f)

        ink(110..500, 299..300)
        val line = form.spotAt(Offset(120f, 145f))!!
        assertFalse(line.isCell)
        assertEquals(line.box.bottom - 3f, line.lineOf(12f).baselinePt, 0.01f)
    }

    @Test
    fun `text keeps clear of a label that is not above the finger`() {
        frame(100..500, 100..148)
        print(108..200, 104..116)
        val spot = form.spotAt(Offset(200f, 66f))!!
        assertEquals("it starts at the side of the cell", 51f, spot.box.left, 1.5f)
        assertTrue("under the label", spot.box.top >= 58.5f)
    }

    @Test
    fun `a line right above another and a narrow box are both found`() {
        ink(110..500, 199..200)
        ink(60..560, 206..207)
        assertEquals(99.5f, form.spotAt(Offset(120f, 92f))!!.box.bottom, 1f)

        frame(100..500, 300..340)
        ink(460..461, 300..340)
        assertEquals("beside its neighbour", 18f, form.spotAt(Offset(240f, 160f))!!.box.width, 1.5f)
    }

    @Test
    fun `an answer stands level with the print it continues`() {
        frame(100..500, 100..160)
        print(106..120, 136..152)
        val spot = form.spotAt(Offset(120f, 66f))!!
        assertTrue("after the print", spot.box.left >= 58f)
        assertEquals("on its baseline", 76.5f, spot.lineOf(10f).baselinePt, 0.6f)
    }

    @Test
    fun `a cell above a shaded row is found`() {
        frame(100..500, 100..148)
        ink(100..500, 148..190)
        val spot = form.spotAt(Offset(200f, 66f))!!
        assertEquals(73.5f, spot.box.bottom, 1f)
        assertTrue(spot.isCell)
    }

    @Test
    fun `cells of nearly one height get one size`() {
        val sizes = listOf(12.7f, 12.9f, 13.2f).map { height ->
            PaperSpot(Rect(0f, 0f, 90f, height), isSquare = false).lineOf(12f).sizePt
        }
        assertEquals(listOf(9.5f, 9.5f, 9.5f), sizes)
    }

    @Test
    fun `text leans with the line of a crooked scan`() {
        (100..500).forEach { x -> ink(x..x, 200 + (x - 100) / 50..201 + (x - 100) / 50) }
        val spot = form.spotAt(Offset(200f, 98f))!!
        assertEquals(1.15f, spot.tiltDegrees, 0.1f)
        assertEquals("its height is the line's where the text starts", 100f, spot.box.bottom, 1f)
        assertEquals(0f, form.also { ink(110..500, 299..300) }.spotAt(Offset(120f, 145f))!!.tiltDegrees)
    }

    @Test
    fun `a cell of a page turned either way is written on from its side`() {
        listOf(0.05f, -0.05f).forEach { lean ->
            pixels.fill(PAPER)
            fun rowAt(x: Int) = 200 + ((x - 300) * lean).roundToInt()
            (100..500).forEach { x -> ink(x..x, rowAt(x)..rowAt(x) + 3) }
            (0..80).forEach { up ->
                val shift = (up * lean).roundToInt()
                ink(101 + shift..103 + shift, rowAt(100) - up..rowAt(100) - up)
            }
            val spot = form.spotAt(Offset(150f, 92f))!!
            assertEquals("leaning $lean", 51f, spot.box.left, 1.5f)
            assertTrue(spot.isCell)
            assertNull("its side is not print", spot.printLiftPt)
            assertEquals(2.86f * lean / 0.05f, spot.tiltDegrees, 0.1f)
            assertEquals("its side takes no room away", 40f, spot.box.height, 1f)
        }
    }

    @Test
    fun `a small square is for ticking`() {
        frame(200..224, 100..124)
        val spot = form.spotAt(Offset(106f, 56f))!!
        assertTrue(spot.isSquare)
        assertEquals(12f, spot.box.width, 1f)
        assertNull("beside it there is nothing", form.spotAt(Offset(130f, 56f)))
    }

    @Test
    fun `print is not a line`() {
        print(40..560, 200..216)
        assertNull(form.spotAt(Offset(150f, 93f)))
        assertNull("nor is bare paper", form.spotAt(Offset(150f, 30f)))
        assertNull("nor a place off the page", form.spotAt(Offset(-5f, 900f)))
    }

    @Test
    fun `a grey and grainy photo works as well`() {
        val random = Random(1)
        ink(110..500, 199..200)
        for (i in pixels.indices) pixels[i] = (pixels[i] * 0.7f).toInt() + random.nextInt(-12, 12)
        assertTrue(form.spotAt(Offset(120f, 92f))!!.box.width > 180f)
    }

    private companion object {
        const val PAPER = 245
        const val INK = 40
    }
}
