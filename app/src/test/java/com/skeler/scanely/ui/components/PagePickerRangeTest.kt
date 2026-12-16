package com.skeler.scanely.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the picker sends: compact ranges, because the Worker takes at most 64 comma-separated parts. */
class PagePickerRangeTest {

    @Test
    fun `the first 100 of 180 pages go as one range`() {
        assertEquals("1-100", rangeFor((1..100).toSet(), total = 180))
    }

    @Test
    fun `tapped pages fold into the fewest ranges, in order`() {
        assertEquals("3,7-9,150", rangeFor(setOf(150, 8, 3, 9, 7), total = 180))
    }

    @Test
    fun `every page is the whole document, sent without a range`() {
        assertNull(rangeFor((1..12).toSet(), total = 12))
    }
}
