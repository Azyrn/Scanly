package com.skeler.scanely.core.pdfeditor.engine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding what a form prints beside a field. */
class PageLabelTest {
    private val field = Rect(200f, 100f, 400f, 120f)

    /** [text] set from [left] on, 5 pt a letter, on the line whose middle is at [middle]. */
    private fun page(vararg runs: Triple<String, Float, Float>): PageTextSnapshot {
        val text = runs.joinToString("") { it.first }
        val boxes = runs.flatMap { (run, left, middle) ->
            run.indices.map { if (run[it] == ' ') Rect.Zero else Rect(Offset(left + it * 5f, middle - 4f), Size(5f, 8f)) }
        }
        return PageTextSnapshot(boxes, FloatArray(text.length) { 8f }, text)
    }

    @Test
    fun aLatinLabelIsFoundOnTheLeft() {
        val label = page(Triple("Last name", 150f, 110f), Triple("other line", 150f, 140f))
            .labelBeside(field, isRightToLeft = false, reachPt = 160f)
        assertEquals(Rect(150f, 106f, 195f, 114f), label)
    }

    @Test
    fun anArabicLabelIsFoundOnTheRightEvenFarFromItsField() {
        val page = page(Triple("المدينة", 500f, 110f))
        assertTrue(page.isRightToLeft)
        assertEquals(535f, page.labelBeside(field, isRightToLeft = true, reachPt = 160f)!!.right, 0f)
    }

    @Test
    fun textBeyondAWideGapBelongsToSomethingElse() {
        val label = page(Triple("City", 170f, 110f), Triple("Far", 60f, 110f))
            .labelBeside(field, isRightToLeft = false, reachPt = 160f)
        assertEquals(170f, label!!.left, 0f)
    }

    @Test
    fun nothingWithinReachIsNoLabel() {
        val page = page(Triple("Far", 20f, 110f))
        assertFalse(page.isRightToLeft)
        assertNull(page.labelBeside(field, isRightToLeft = false, reachPt = 100f))
    }
}
