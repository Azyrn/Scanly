/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.stamp

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StampGripTest {

    private val page = Size(600f, 800f)
    private val stamp = PdfEdit.Stamp(0, Rect(200f, 300f, 400f, 400f), "art:paye")

    private fun assertNear(expected: Offset, actual: Offset) = assertEquals(0f, (expected - actual).getDistance(), 0.01f)

    @Test
    fun `the handles turn with the stamp`() {
        assertNear(Offset(410f, 410f), stamp.gripAt(StampGrip.RESIZE, 10f))
        // A quarter turn clockwise brings the corner at the bottom right to the bottom left.
        assertNear(Offset(240f, 460f), stamp.copy(rotationDegrees = 90f).gripAt(StampGrip.RESIZE, 10f))
    }

    @Test
    fun `a finger holds the stamp, a handle or nothing`() {
        assertEquals(StampGrip.MOVE, stamp.gripUnder(Offset(300f, 350f), 10f, 20f))
        assertEquals(StampGrip.DELETE, stamp.gripUnder(Offset(192f, 288f), 10f, 20f))
        assertEquals(StampGrip.ROTATE, stamp.gripUnder(Offset(412f, 286f), 10f, 20f))
        assertNull(stamp.gripUnder(Offset(100f, 100f), 10f, 20f))
        assertNull("the box it had before it was turned", stamp.copy(rotationDegrees = 90f).gripUnder(Offset(210f, 350f), 10f, 20f))
    }

    @Test
    fun `resizing keeps the shape and the centre`() {
        val half = stamp.dragged(StampGrip.RESIZE, Offset(400f, 400f), Offset(350f, 375f), page)
        assertEquals(Rect(250f, 325f, 350f, 375f), half.box)
        val least = stamp.dragged(StampGrip.RESIZE, Offset(400f, 400f), Offset(300f, 350f), page)
        assertEquals(2f, least.box.width / least.box.height, 0.001f)
        assertEquals(28f, least.box.width, 0.001f)
    }

    @Test
    fun `turning settles where it is nearly straight`() {
        val from = Offset(500f, 350f)
        assertEquals(90f, stamp.dragged(StampGrip.ROTATE, from, Offset(302f, 550f), page).rotationDegrees, 0f)
        assertEquals(20f, stamp.dragged(StampGrip.ROTATE, from, Offset(300f + 187.94f, 350f + 68.4f), page).rotationDegrees, 0.1f)
        assertEquals(-90f, stamp.dragged(StampGrip.ROTATE, from, Offset(300f, 100f), page).rotationDegrees, 0f)
    }

    @Test
    fun `a stamp can't be lost beside the page`() {
        val moved = stamp.dragged(StampGrip.MOVE, Offset(300f, 350f), Offset(-900f, 900f), page)
        assertNear(Offset(0f, 800f), moved.box.center)
        assertEquals(stamp.key, moved.key)
    }
}
