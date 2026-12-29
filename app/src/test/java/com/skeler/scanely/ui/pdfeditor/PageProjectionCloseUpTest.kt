package com.skeler.scanely.ui.pdfeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the page goes when a form field is opened for typing. */
class PageProjectionCloseUpTest {
    // A4 portrait on a phone; the panel and keyboard hide the lower 1000 px.
    private val page = PageProjection(Size(1080f, 1740f), pageWidthPt = 595f, pageHeightPt = 842f, covered = 1000f)
    private val visible = 740f

    private fun PageProjection.shown(box: Rect) = Rect(toCanvas(box.topLeft), toCanvas(box.bottomRight))

    private fun assertInSight(view: PageProjection, box: Rect) {
        val shown = view.shown(box)
        assertTrue("$shown", shown.left >= 0f && shown.right <= 1080f && shown.top >= 0f && shown.bottom <= visible)
    }

    @Test
    fun everyFieldEndsUpAboveTheKeyboardWhereverItIs() {
        for (rotation in listOf(0, 90, 180, 270)) {
            for (y in 0..820 step 20) {
                for (x in 0..495 step 45) {
                    val box = Rect(Offset(x.toFloat(), y.toFloat()), Size(100f, 20f))
                    assertInSight(page.copy(rotation = rotation).closeUpOn(box), box)
                }
            }
        }
    }

    @Test
    fun theFirstFieldIsZoomedTo() {
        assertTrue(page.closeUpOn(Rect(100f, 200f, 250f, 218f)).zoom > 1.4f)
    }

    @Test
    fun theNextFieldBesideItMovesNothing() {
        val first = page.closeUpOn(Rect(60f, 300f, 160f, 318f))
        assertEquals(first, first.closeUpOn(Rect(180f, 300f, 280f, 318f)))
    }

    @Test
    fun theNextFieldBelowOnlyScrolls() {
        var view = page.closeUpOn(Rect(60f, 100f, 260f, 118f))
        for (y in 125..800 step 25) {
            val next = view.closeUpOn(Rect(60f, y.toFloat(), 260f, y + 18f))
            assertEquals(view.zoom, next.zoom, 0f)
            assertEquals(view.pan.x, next.pan.x, 0.01f)
            assertTrue(view.pan.y - next.pan.y in -0.01f..25f * view.scale + 0.01f)
            view = next
        }
    }

    @Test
    fun aFieldAsWideAsThePageKeepsTheZoomAndShowsWhereItsTextStarts() {
        val wide = Rect(40f, 300f, 555f, 318f)
        val before = page.closeUpOn(Rect(60f, 100f, 160f, 118f))
        val leftToRight = before.closeUpOn(wide)
        val rightToLeft = before.closeUpOn(wide, isRightToLeft = true)
        assertEquals(before.zoom, leftToRight.zoom, 0f)
        assertEquals(before.zoom, rightToLeft.zoom, 0f)
        assertTrue(leftToRight.shown(wide).left in 0f..100f)
        assertTrue(rightToLeft.shown(wide).right in 980f..1080f)
    }

    @Test
    fun aWideScreenDoesNotBlowThePageUp() {
        val sideways = PageProjection(Size(2340f, 420f), pageWidthPt = 595f, pageHeightPt = 842f)
        assertEquals(6f, sideways.closeUpOn(Rect(100f, 200f, 250f, 218f), largest = 6f).zoom, 0f)
    }

    @Test
    fun thePageStaysPutWhenTheBarAboveItMakesRoom() {
        val before = PageProjection(Size(2340f, 420f), 595f, 842f, zoom = 5f, pan = Offset(30f, -200f))
        val after = before.raised(187f)
        assertEquals(607f, after.containerSize.height, 0f)
        listOf(Offset(0f, 0f), Offset(100f, 700f)).forEach { point ->
            assertEquals(before.toCanvas(point).x, after.toCanvas(point).x, 0.01f)
            // The container's top is 187 px higher on the screen, so the same place is that much lower in it.
            assertEquals(before.toCanvas(point).y + 187f, after.toCanvas(point).y, 0.01f)
        }
        val back = after.lowered()
        assertEquals(before.zoom, back.zoom, 0.0001f)
        assertEquals(before.pan.y, back.pan.y, 0.001f)
    }

    @Test
    fun aZoomTheFingersChoseIsKept() {
        val pinched = page.copy(zoom = 2.5f)
        assertEquals(2.5f, pinched.closeUpOn(Rect(250f, 400f, 330f, 418f)).zoom, 0f)
    }

    @Test
    fun aFieldTallerThanTheBandShowsItsFirstLine() {
        val tall = Rect(60f, 300f, 300f, 700f)
        assertTrue(page.closeUpOn(tall).shown(tall).top in 0f..visible / 2f)
    }
}
