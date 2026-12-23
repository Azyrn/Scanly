package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.pdftools.pdf2office.exact.Segment
import com.skeler.scanely.core.pdftools.pdf2office.exact.TextStyle
import com.skeler.scanely.core.pdftools.pdf2office.exact.Token
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannedPagesTest {

    private val style = TextStyle(OfficeFamily.ARIAL, arabic = false, bold = false, italic = false, sizePt = 10f, argb = 0)

    private fun page(vararg lines: Pair<String, Float>) = ExactPageLayout(
        595f,
        842f,
        lines.map { (text, top) ->
            val token = Token(text, style, 72f, 300f, spaceBefore = false, raisePt = 0f)
            ExactLayout.block(listOf(Segment(listOf(token), 842f - top, 10f, rtl = false, angleDeg = 0)))
        }
    )

    @Test
    fun aGuidesStepIsTheTextAndItsScreenshotIsNot() {
        assertTrue(hasTypedSentence(page("4. Click on the Add to Map button for the data sets you need." to 50f)))
        assertTrue(hasTypedSentence(page("ما هي مجموعات البيانات التي تهتم بها في هذا التقرير؟" to 50f)))
    }

    @Test
    fun titlesAndFootersLeaveAPageAScan() {
        assertFalse(hasTypedSentence(page()))
        assertFalse(hasTypedSentence(page("RAPPORTS DES COMMISSAIRES AUX COMPTES" to 60f, "Page 21." to 820f)))
        assertFalse(hasTypedSentence(page("Confidential. All rights reserved by the company." to 820f)))
    }
}
