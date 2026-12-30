/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.skeler.scanely.core.pdfeditor.engine.LetterMeasure
import com.skeler.scanely.core.pdfeditor.engine.PageTurn
import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.TypedLook
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagePrintTest {

    private val times = PrintFace(OfficeFamily.TIMES)
    private val field = Rect(100f, 100f, 300f, 115f)

    private fun run(x: Float, y: Float, style: FormTextStyle, isArabic: Boolean = false, letters: Int = 12) =
        PrintRun(Rect(x, y, x + 80f, y + style.sizePt), style, isArabic, letters)

    @Test
    fun `an answer looks like the label beside it`() {
        val label = FormTextStyle(times, 7f, 0xFF112233.toInt())
        val print = PagePrint(listOf(run(15f, 102f, label), run(15f, 300f, FormTextStyle(PrintFace(), 9f, BLACK), letters = 90)))
        assertEquals(label, print.styleFor(field, "Rabat"))
    }

    @Test
    fun `the title right above the first line is not its label`() {
        val label = FormTextStyle(times, 9f, BLACK)
        val title = FormTextStyle(times.copy(isBold = true), 20f, BLACK)
        val print = PagePrint(listOf(run(100f, 79f, title), run(15f, 60f, label, letters = 60)))
        assertEquals(label, print.styleFor(field, "Rabat"))
    }

    @Test
    fun `a title nearer than the label in the row of the field is still no label`() {
        val label = FormTextStyle(times, 11f, BLACK)
        val title = FormTextStyle(times, 17f, BLACK)
        val print = PagePrint(listOf(run(160f, 65f, title), run(396f, 104f, label), run(396f, 135f, label)))
        assertEquals(label, print.styleFor(field, "Rabat"))
    }

    @Test
    fun `the heading under a line is not its label`() {
        val label = FormTextStyle(times, 9f, BLACK)
        val heading = FormTextStyle(times.copy(isBold = true), 10f, BLACK)
        val print = PagePrint(listOf(run(100f, 85f, label), run(100f, 117f, heading, letters = 30)))
        assertEquals(label, print.styleFor(field, "Rabat"))
    }

    @Test
    fun `on a form in two languages each answer follows its own script`() {
        val latin = FormTextStyle(times, 9f, BLACK)
        val arabic = FormTextStyle(times, 11f, BLACK)
        val print = PagePrint(listOf(run(15f, 102f, latin), run(330f, 102f, arabic, isArabic = true)))
        assertEquals(latin, print.styleFor(field, "Rabat"))
        assertEquals(arabic, print.styleFor(field, "الرباط"))
    }

    @Test
    fun `a chosen font or size leaves the rest to the print`() {
        val print = FormTextStyle(times.copy(isBold = true), 7f, 0xFF112233.toInt())
        assertEquals(print.copy(sizePt = 9f), TypedLook(sizePt = 9f).over(print))
        assertEquals(
            print.copy(face = PrintFace(OfficeFamily.CALIBRI, isBold = true)),
            TypedLook(font = OfficialFont.CALIBRI_LIKE).over(print)
        )
    }

    @Test
    fun `a page's own text tells its font, size and colour`() {
        val print = DigitalPrint(UPRIGHT, HalfEm).read(typed("Name and address of the payer", "TimesNewRomanPSMT", 8f))!!
        assertEquals(FormTextStyle(times, 8f, BLACK), print.styleFor(field, "Rabat"))
    }

    @Test
    fun `letters drawn larger than ours at the same size make the answer larger`() {
        val tall = typed("Name and address of the payer", "TimesNewRomanPSMT", 8f, rise = 0.77f)
        assertEquals(8.8f, DigitalPrint(UPRIGHT, HalfEm).read(tall)!!.styleFor(field, "Rabat")!!.sizePt, 0.05f)
    }

    @Test
    fun `a scan has no text of its own`() {
        assertNull(DigitalPrint(UPRIGHT, HalfEm).read(typed("Page 1", "ArialMT", 8f)))
        assertNull(DigitalPrint(UPRIGHT, HalfEm).read(typed("Every line of a scanned form", "GlyphLessFont", 8f, mode = 3)))
    }

    /** One line of [text] from the left at y 700 of a page 800 high, in letters half an em wide. */
    private fun typed(text: String, font: String, size: Float, rise: Float = 0.7f, mode: Int = 0) =
        text.mapIndexed { i, letter ->
            val x = 20f + i * size / 2
            PdfiumChar(
                letter.code, x, 700f, x, 700f, x + size / 2, 700f + size * rise,
                size, 1f, 0f, 0f, 1f, font, 0, 400, BLACK, 0, mode
            )
        }

    /** Every letter as [typed] lays it out. */
    private object HalfEm : LetterMeasure {
        override fun widthOf(face: PrintFace, text: String, sizePt: Float) = text.length * sizePt / 2
        override fun inkOf(face: PrintFace, text: String) = Rect(0f, -0.7f, text.length / 2f, 0f)
    }

    private companion object {
        const val BLACK = 0xFF shl 24
        val UPRIGHT = PageTurn(Offset(0f, 800f), Offset(1f, 0f), Offset(0f, -1f))
    }
}
