package com.skeler.scanely.ui.pdfeditor

import org.junit.Assert.assertEquals
import org.junit.Test

/** How much of the page counts as hidden while a field is typed into. */
class FormCloseUpTest {
    private val closeUp = FormCloseUp()

    @Test
    fun theTallestCoverIsKeptSoThePageStaysPutWhenTheKeyboardChanges() {
        closeUp.onCover(900)
        closeUp.onCover(300)
        assertEquals(900f, closeUp.coverOf(1740f), 0f)
    }

    @Test
    fun onItsSideThePageIsPlacedForWhatShowsNow() {
        closeUp.onCover(500)
        assertEquals("some of the page always counts as in sight", 357f, closeUp.coverOf(420f), 0.01f)
        closeUp.onCover(20)
        assertEquals(20f, closeUp.coverOf(420f), 0f)
    }

    @Test
    fun aPanelLowerThanTheToolsHidesNothing() {
        closeUp.onCover(-40)
        assertEquals(0f, closeUp.coverOf(420f), 0f)
    }
}
