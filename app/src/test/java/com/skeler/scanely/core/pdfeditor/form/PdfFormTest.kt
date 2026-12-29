package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import com.skeler.scanely.core.pdfeditor.model.EditSession
import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFormTest {

    private fun box(name: String, type: String, y: Int, more: String = "", page: Int = 0, flags: Int = 0) =
        """{"name":"$name","type":"$type","flags":$flags,"box":[10,$y,110,${y + 12}],"width":100,"height":12,"page":$page,"index":0$more}"""

    private fun form(vararg boxes: String, more: String = "") = PdfForm.parse("""{"widgets":[${boxes.joinToString()}]$more}""")!!

    @Test
    fun `a document without a form has none`() {
        assertNull(PdfForm.parse(""))
        assertTrue(PdfForm.parse("""{"xfa":true,"widgets":[]}""")!!.isXfaOnly)
        assertFalse(form(box("a", "Tx", 0), more = ""","xfa":true""").isXfaOnly)
    }

    @Test
    fun `boxes with one name are one field`() {
        val form = form(box("a", "Tx", 0), box("b", "Tx", 20), box("a", "Tx", 40, page = 1))
        assertEquals(listOf("a", "b"), form.fields.map { it.name })
        assertEquals(listOf(0, 1), form.field("a")!!.widgets.map { it.page })
    }

    @Test
    fun `a locked field is only typed when its script can't be followed`() {
        fun locked(script: String) = form(box("t", "Tx", 0, ""","calculate":"$script"""", flags = 1)).field("t")!!.isFillable
        assertFalse(locked(""))
        assertFalse(locked("AFSimple_Calculate('SUM', new Array('a'));"))
        assertTrue(locked("someFunction();"))
    }

    @Test
    fun `a tap finds the nearest box in reach`() {
        val form = form(box("a", "Tx", 0), box("b", "Tx", 20))
        assertEquals("a", form.at(0, Offset(50f, 5f))?.first?.name)
        assertEquals("b", form.at(0, Offset(50f, 17f))?.first?.name)
        assertNull(form.at(0, Offset(50f, 60f)))
        assertNull(form.at(1, Offset(50f, 5f)))
    }

    @Test
    fun `next and previous go through the fields for text and stop at the ends`() {
        val form = form(box("a", "Tx", 0), box("tick", "Btn", 20), box("b", "Tx", 40))
        assertEquals("b", form.after("a")?.name)
        assertEquals("a", form.before("b")?.name)
        assertNull(form.after("b"))
        assertNull(form.before("a"))
    }

    @Test
    fun `a radio button stays on and a check box goes off again`() {
        val radio = form(box("r", "Btn", 0, ""","state":"M"""", flags = 32768)).field("r")!!
        val check = form(box("c", "Btn", 0, ""","state":"On"""")).field("c")!!
        assertEquals("M", radio.toggled("M", radio.widgets.first()))
        assertEquals("On", check.toggled("Off", check.widgets.first()))
        assertEquals("Off", check.toggled("On", check.widgets.first()))
    }

    @Test
    fun `text settings and colours are read`() {
        assertEquals(FormTextStyle(PrintFace(OfficeFamily.TIMES), 9f, 0xFF0000FF.toInt()), textStyle("0 0 1 rg /TiRo 9 Tf"))
        assertEquals(FormTextStyle(PrintFace(), 0f, 0xFF000000.toInt()), textStyle("/Helv 0 Tf 0 g"))
        assertEquals(0xFFFF0000.toInt(), argb(listOf(0f, 1f, 1f, 0f)))
        assertNull(argb(emptyList()))
    }

    @Test
    fun `a field is written in the weight and family of the form's own font`() {
        val bold = PrintFace(OfficeFamily.ARIAL, isBold = true)
        assertEquals(bold, textStyle("/HeBo 10 Tf 0 g").face)
        assertEquals(bold, textStyle("/HelveticaLTStd-Bold 9.00 Tf 0 0 0.502 rg").face)
        assertEquals("the table wins over the name", bold, textStyle("/F1 9 Tf", mapOf("F1" to bold)).face)
        assertEquals(PrintFace(OfficeFamily.TIMES), PrintFace.named("TimesNewRomanPSMT"))
        assertEquals(PrintFace(OfficeFamily.CALIBRI, isItalic = true), PrintFace.named("ABCDEF+MyriadPro-It"))
        assertEquals(PrintFace(isNarrow = true), PrintFace.named("ArialNarrow"))
        assertEquals("a name that says nothing", PrintFace(OfficeFamily.TIMES), PrintFace.named("F7", flags = 2))
    }

    @Test
    fun `the form's font table reaches its fields`() {
        val form = PdfForm.parse(
            """{"fonts": {"F1": {"name": "Georgia-Bold", "flags": 34}}, "widgets": [{"name": "a", "type": "Tx",
            "font": "/F1 9 Tf 0 g", "box": [0, 0, 9, 9], "width": 9, "height": 9, "page": 0, "index": 0}]}"""
        )!!
        assertEquals(PrintFace(OfficeFamily.TIMES, isBold = true), form.field("a")!!.style.face)
    }

    @Test
    fun `a page is matched to the font most of it is printed in`() {
        fun print(text: String, font: String, mode: Int = 0) = text.map {
            PdfiumChar(it.code, 0f, 0f, 0f, 0f, 5f, 8f, 9f, 1f, 0f, 0f, 1f, font, 0, 400, 0, 0, mode)
        }
        val body = print("Every line of a printed form", "TimesNewRomanPSMT")
        assertEquals(OfficialFont.SERIF, printedFont(print("Heading", "Arial-BoldMT") + body))
        assertNull("too little to go by", printedFont(print("Page 1", "ArialMT")))
        assertNull("the hidden text of a scan", printedFont(print("Every line of a scanned form", "GlyphLessFont", mode = 3)))
    }

    @Test
    fun `a machine name reads as words`() {
        assertEquals("first name", readableName("topmostSubform[0].Page1[0].first_name[0]"))
        assertEquals("last Name", readableName("lastName"))
    }

    @Test
    fun `everyday details are recognised in several languages`() {
        assertEquals(FormDetail.LAST_NAME, detailIn("Last Name (Family Name)"))
        assertEquals(FormDetail.EMAIL, detailIn("Employee's E-mail Address"))
        assertEquals(FormDetail.FIRST_NAME, detailIn("Prénom(s)"))
        assertEquals(FormDetail.FULL_NAME, detailIn("الاسم الكامل"))
        assertEquals(FormDetail.CITY, detailIn("المدينة"))
        assertEquals(FormDetail.POSTCODE, detailIn("Código postal"))
        assertNull("not the user's own", detailIn("Employer's name"))
        assertNull("nor the user's father's", detailIn("اسم الأب"))
        assertNull(detailIn("Enter the name and address shown on your last return or leave blank"))
        assertNull(detailIn("Total income"))
    }

    @Test
    fun `the last value staged for a field is the one saved`() {
        val session = EditSession()
        assertTrue(session.plan().isEmpty)
        session.push(PdfEdit.FillField("a", "1"))
        session.push(PdfEdit.FillField("a", "2"))
        assertEquals(mapOf("a" to "2"), session.plan().fields)
        session.undo()
        assertEquals(mapOf("a" to "1"), session.plan().fields)
        session.push(PdfEdit.LockForm)
        assertTrue(session.plan().lockForm)
    }
}
