package com.skeler.scanely.core.pdfeditor.form

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt

/** The order a printed form is filled in, on a page of 400 x 300 points drawn at two pixels to the point. */
class PaperOrderTest {

    private val width = 800
    private val height = 600
    private val pixels = IntArray(width * height) { 255 }
    private var lean = 0f

    private fun sheet() = PaperForm(width, height, 2f) { x, y -> pixels[y * width + x] }.sheet()

    private fun ink(columns: IntRange, rows: IntRange) = rows.forEach { y ->
        columns.forEach { x ->
            val down = y + ((x - width / 2) * lean).roundToInt()
            val across = x - ((y - height / 2) * lean).roundToInt()
            if (down in 0 until height && across in 0 until width) pixels[down * width + across] = 0
        }
    }

    /** Print as an image has it: stems on a baseline. */
    private fun word(left: Int, baseline: Int, letters: Int = 6) =
        repeat(letters) { ink(left + it * 9..left + it * 9 + 2, baseline - 12..baseline) }

    private fun line(left: Int, right: Int, y: Int) = ink(left..right, y..y + 1)

    private fun upright(x: Int, top: Int, bottom: Int) = ink(x..x + 1, top..bottom)

    /** A label and the line to write on, which is on its right, or on its left in Arabic. */
    private fun question(left: Int, y: Int, isRightToLeft: Boolean = false) {
        word(if (isRightToLeft) left + 230 else left, y - 2)
        line(if (isRightToLeft) left else left + 80, if (isRightToLeft) left + 210 else left + 290, y)
    }

    /** The fields' places in filling order, as (left or right half, height of the line). */
    private fun order() = sheet().fields.map { field ->
        val turned = field.box.bottomCenter.let { it.y - (it.x - width / 4) * lean }
        (if (field.box.center.x < width / 4) "left" else "right") to (turned / 10).roundToInt() * 10
    }

    private fun columns(vararg rows: Int, first: String, second: String) =
        rows.map { first to it } + rows.map { second to it }

    @Test
    fun `one side of a divider comes before the other`() {
        listOf(0f, 0.026f, -0.03f).forEach { slope ->
            pixels.fill(255)
            lean = slope
            listOf(160, 240, 320).forEach { y ->
                question(60, y)
                question(440, y)
            }
            upright(400, 100, 350)
            assertEquals("leaning $slope", columns(80, 120, 160, first = "left", second = "right"), order())
        }
    }

    @Test
    fun `an Arabic form starts on the right`() {
        listOf(160, 240, 320).forEach { y ->
            question(60, y, isRightToLeft = true)
            question(440, y, isRightToLeft = true)
        }
        assertEquals(true, sheet().isRightToLeft)
        val rows = listOf(80, 120, 160).flatMap { listOf("right" to it, "left" to it) }
        assertEquals(rows, order())
        upright(400, 100, 350)
        assertEquals(columns(80, 120, 160, first = "right", second = "left"), order())
    }

    @Test
    fun `what is known of the text wins over where the labels stand`() {
        question(60, 160)
        question(440, 160)
        val form = PaperForm(width, height, 2f) { x, y -> pixels[y * width + x] }
        assertEquals(false, form.sheet().isRightToLeft)
        assertEquals(true, form.sheet(isRightToLeft = true).isRightToLeft)
    }

    @Test
    fun `a page without labels does not say how it is read`() {
        line(100, 400, 200)
        assertNull(sheet().isRightToLeft)
    }

    @Test
    fun `level questions without a divider go row by row`() {
        listOf(160, 240, 320).forEach { y ->
            question(60, y)
            question(440, y)
        }
        assertEquals(listOf(80, 120, 160).flatMap { listOf("left" to it, "right" to it) }, order())
    }

    @Test
    fun `level questions under a heading each are two columns`() {
        listOf(false, true).forEach { isRightToLeft ->
            listOf(0f, 0.026f).forEach { slope ->
                pixels.fill(255)
                lean = slope
                listOf(160, 240, 320).forEach { y ->
                    question(60, y, isRightToLeft)
                    question(440, y, isRightToLeft)
                }
                val (near, far) = if (isRightToLeft) "right" to "left" else "left" to "right"
                val rows = listOf(80, 120, 160)
                word(if (isRightToLeft) 670 else 60, 100)
                assertEquals("one heading", rows.flatMap { listOf(near to it, far to it) }, order())
                word(if (isRightToLeft) 290 else 440, 100)
                assertEquals("leaning $slope", columns(80, 120, 160, first = near, second = far), order())
            }
        }
    }

    @Test
    fun `a wide strip of cells is one number but the rows of a table are not`() {
        fun cells(y: Int, count: Int) {
            listOf(y, y + 40).forEach { line(60, 60 + count * 80, it) }
            repeat(count + 1) { upright(60 + it * 80, y, y + 40) }
        }
        cells(100, 8)
        assertEquals(listOf(8), sheet().fields.map { it.cells.size })
        cells(140, 8)
        assertEquals("a table", List(16) { 1 }, sheet().fields.map { it.cells.size })
        pixels.fill(255)
        cells(100, 3)
        assertEquals("day, month, year", List(3) { 1 }, sheet().fields.map { it.cells.size })
    }

    @Test
    fun `rows that can not belong together make two columns`() {
        listOf(120, 180, 240, 300, 360).forEach { question(60, it) }
        listOf(120, 192, 264, 336, 408).forEach { question(440, it) }
        assertEquals(List(5) { "left" } + List(5) { "right" }, order().map { it.first })
    }

    @Test
    fun `the cells of a table go row by row though lines divide its columns`() {
        listOf(100, 180, 260, 340).forEach { line(60, 740, it) }
        listOf(60, 400, 740).forEach { upright(it, 100, 340) }
        listOf(120, 200, 280).forEach { y ->
            word(66, y)
            word(406, y)
        }
        assertEquals(listOf(90, 130, 170).flatMap { listOf("left" to it, "right" to it) }, order())
    }

    @Test
    fun `an amount without a label belongs to the row beside it`() {
        listOf(160, 220, 280).forEach { y ->
            question(60, y)
            line(500, 700, y)
        }
        upright(498, 100, 282)
        upright(700, 100, 282)
        assertEquals(listOf(80, 110, 140).flatMap { listOf("left" to it, "right" to it) }, order())
    }

    @Test
    fun `the tops of blurred letters are no line to write on`() {
        line(100, 180, 200)
        assertEquals(1, sheet().fields.size)
        repeat(10) { ink(100 + it * 8..102 + it * 8, 200..212) }
        assertEquals(0, sheet().fields.size)
    }

    @Test
    fun `a line with a black heading under one end of it is still one`() {
        line(60, 740, 200)
        listOf(60, 740).forEach { upright(it, 150, 200) }
        listOf(60..80, 84..92, 96..130).forEach { ink(it, 200..224) }
        assertEquals(1, sheet().fields.size)
    }
}
