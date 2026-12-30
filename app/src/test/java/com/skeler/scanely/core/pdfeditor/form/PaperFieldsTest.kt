package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.eraseWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** A page of 300 x 200 points at two pixels to the point; everything below is drawn in pixels. */
class PaperFieldsTest {

    private val width = 600
    private val height = 400
    private val pixels = IntArray(width * height) { 255 }
    private var lean = 0f
    private val style = PaperStyle(FormTextStyle(PrintFace(), 10f, Color.Black.toArgb())) { text, size -> text.length * size / 2 }

    private fun form() = PaperForm(width, height, 2f) { x, y -> pixels[y * width + x] }

    private fun fields() = form().sheet().fields

    private fun ink(columns: IntRange, rows: IntRange) = rows.forEach { y ->
        columns.forEach { x ->
            val down = y + ((x - 300) * lean).roundToInt()
            val across = x - ((y - 200) * lean).roundToInt()
            if (down in 0 until height && across in 0 until width) pixels[down * width + across] = 0
        }
    }

    private fun frame(left: Int, top: Int, right: Int, bottom: Int) {
        ink(left..right, top..top + 1)
        ink(left..right, bottom..bottom + 1)
        ink(left..left + 1, top..bottom)
        ink(right..right + 1, top..bottom)
    }

    /** Cells of 28 x 48 pixels that share their sides, as for a social security number. */
    private fun cells(left: Int, count: Int) = repeat(count) { frame(left + it * 28, 100, left + (it + 1) * 28, 148) }

    @Test
    fun `the cells of a number are one field, and a gap starts the next one`() {
        listOf(0f, 0.026f, -0.044f).forEach { slope ->
            pixels.fill(255)
            lean = slope
            cells(100, 3)
            ink(196..204, 124..125)
            cells(216, 2)
            assertEquals("leaning $slope", listOf(3, 2), fields().map { it.cells.size })
        }
    }

    @Test
    fun `a number is written one character to a cell`() {
        cells(100, 3)
        val answer = fields().single().written(0, "789", style)!!
        val boxes = answer.marks.filterIsInstance<PdfEdit.TextBox>()
        assertEquals(listOf("7", "8", "9"), boxes.map { it.text })
        // Five points wide in cells of fourteen, so each in the middle of its own.
        boxes.forEachIndexed { i, box -> assertEquals(50 + 14f * i + 7f, box.box.left + 2.5f, 1f) }
        assertEquals(1, boxes.map { it.baselinePt }.distinct().size)
    }

    @Test
    fun `a space leaves its cell empty and a short number the last ones`() {
        cells(100, 4)
        val answer = fields().single().written(0, "7 9", style)!!
        assertEquals(listOf("7", "9"), answer.marks.map { (it as PdfEdit.TextBox).text })
        assertNull(fields().single().written(0, "  ", style))
    }

    @Test
    fun `small squares side by side are each for ticking`() {
        frame(100, 100, 118, 118)
        frame(130, 100, 148, 118)
        assertEquals(listOf(true, true), fields().map { it.isSquare })
    }

    @Test
    fun `fields come in reading order`() {
        frame(300, 100, 500, 140)
        frame(50, 100, 250, 140)
        frame(50, 200, 250, 240)
        assertEquals(listOf(25f to 70f, 150f to 70f, 25f to 120f), fields().map {
            (it.box.left - 1).roundToInt().toFloat() to it.box.bottom.roundToInt().toFloat()
        })
    }

    @Test
    fun `the gap between two frames is no field`() {
        frame(50, 100, 400, 140)
        frame(50, 170, 400, 210)
        assertEquals(2, fields().size)
    }

    @Test
    fun `the rest of a line after a heading is no field, but after a colon it is`() {
        ink(50..500, 200..201)
        // Letters: stems on a baseline above the line.
        (60..200 step 8).forEach { ink(it..it + 3, 180..192) }
        assertEquals(emptyList<PaperField>(), fields())
        ink(208..210, 182..184)
        ink(208..210, 190..192)
        assertEquals(105f, fields().single().box.left, 2f)
    }

    @Test
    fun `erasing any character takes the whole answer`() {
        cells(100, 3)
        val answer = fields().single().written(0, "789", style)!!
        assertNull(answer.eraseWith(Offset(250f, 20f), 5f))
        assertEquals(emptyList<PdfEdit.Marking>(), answer.eraseWith(Offset(56f, 68f), 4f))
    }

    @Test
    fun `a tap on one cell takes the whole number, before the page is looked over too`() {
        listOf(0f, 0.026f, -0.044f).forEach { slope ->
            pixels.fill(255)
            lean = slope
            cells(270, 3)
            val tapped = form().fieldAt(Offset(156f, 60f))!!
            assertEquals("leaning $slope", 3, tapped.cells.size)
            assertTrue("leaning $slope", tapped.isSameAs(fields().single()))
        }
    }

    @Test
    fun `a tap that just misses a field still finds it, one further off does not`() {
        cells(100, 3)
        val fields = fields()
        assertEquals(fields.single(), fields.nearest(Offset(60f, 43f)))
        assertNull(fields.nearest(Offset(60f, 30f)))
    }

    @Test
    fun `an Arabic word goes into the cells from the right, a number from the left`() {
        val cells = List(3) { PaperSpot(Rect(it * 20f, 0f, it * 20f + 20f, 20f), isSquare = false, isCell = true) }
        fun written(text: String) = PaperField(cells).written(0, text, style)!!.marks
            .map { it as PdfEdit.TextBox }.sortedBy { it.box.left }.joinToString("") { it.text }
        assertEquals("مرع", written("عرم"))
        assertEquals("123", written("123"))
    }

    @Test
    fun `on a form read from the right a number starts at the right`() {
        ink(100..400, 200..201)
        val arabic = style.copy(isRightToLeft = true)
        fun write(place: PaperField, text: String) =
            (place.written(0, text, arabic)!!.marks.single() as PdfEdit.TextBox).box.left
        // Two characters of five points, two points from the end of the line at 200.
        assertEquals(188f, write(fields().single(), "45"), 1.5f)
        assertEquals("Arabic is laid out from the right by itself", 52f, write(fields().single(), "سلا"), 1.5f)
        val free = freePlace(Offset(120f, 60f), 300f, 10f, isRightToLeft = true)
        assertEquals(120f, free.box.right, 0f)
        assertEquals(108f, write(free, "45"), 0.01f)
    }

    @Test
    fun `a tap where nothing is printed writes and marks right there`() {
        val text = freePlace(Offset(40f, 60f), 300f, 10f).written(0, "Rabat", style)!!.marks.single() as PdfEdit.TextBox
        assertEquals(42f, text.box.left, 0.01f)
        assertEquals(70f, text.baselinePt!!, 0.01f)
        assertEquals(10f, text.sizePt, 0f)
        val mark = freeSquare(Offset(40f, 60f), 10f).marked(0, FormMark.TICK, Color.Black)
        assertNotNull(mark.eraseWith(Offset(40f, 62f), 5f))
        assertTrue(mark.field.box.contains(Offset(40f, 60f)))
    }

    @Test
    fun `an answer in a tall cell starts at its top and takes more lines, smaller only when they run out`() {
        val cell = PaperField(PaperSpot(Rect(100f, 100f, 200f, 140f), isSquare = false, isCell = true))
        fun lineOf(text: String) = cell.written(0, text, style)!!.marks.single() as PdfEdit.TextBox
        val short = lineOf("Rabat")
        assertEquals(100f + 11.7f, short.baselinePt!!, 0.01f)
        assertTrue(short.isBlock)
        // Three lines of 19 letters each.
        assertEquals(10f, lineOf("x".repeat(50)).sizePt, 0f)
        assertTrue(lineOf("x".repeat(120)).sizePt < 10f)
        assertTrue(cell.isTall)
        assertTrue(!PaperField(PaperSpot(Rect(0f, 0f, 90f, 14f), isSquare = false, isCell = true)).isTall)
    }
}
