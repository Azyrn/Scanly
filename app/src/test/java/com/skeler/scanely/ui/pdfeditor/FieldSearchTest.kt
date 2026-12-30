package com.skeler.scanely.ui.pdfeditor

import androidx.compose.ui.geometry.Rect
import com.skeler.scanely.core.pdfeditor.form.FormField
import com.skeler.scanely.core.pdfeditor.form.FormFieldType
import com.skeler.scanely.core.pdfeditor.form.FormWidget
import com.skeler.scanely.core.pdfeditor.form.PaperSheet
import com.skeler.scanely.core.pdfeditor.form.PdfForm
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a page tells that it is still being looked over for places to fill in. */
class FieldSearchTest {
    private val paper = PageEditorUiState(tool = EditorTool.FORM)

    @Test
    fun aPrintedFormIsSearchedPageByPage() {
        val state = paper.copy(paper = mapOf(0 to PaperSheet()))
        assertFalse("a page where nothing was found is done too", state.isSearching(0))
        assertTrue(state.isSearching(1))
    }

    @Test
    fun aFormWithFieldsOfItsOwnIsNeverSearched() {
        val widget = FormWidget(page = 0, index = 0, box = Rect(0f, 0f, 100f, 20f))
        val field = FormField("name", FormFieldType.TEXT, label = "Name", value = "", widgets = listOf(widget))
        assertFalse(paper.copy(form = PdfForm(listOf(field))).isSearching(0))
    }

    @Test
    fun otherToolsDoNotSearch() {
        assertFalse(paper.copy(tool = EditorTool.INK).isSearching(0))
        assertFalse(paper.copy(tool = null).isSearching(0))
    }
}
