package com.skeler.scanely.ui.incoming

import com.skeler.scanely.core.pdftools.MIME_DOCX
import com.skeler.scanely.core.pdftools.MIME_PDF
import com.skeler.scanely.core.pdftools.PdfTool
import com.skeler.scanely.core.pdftools.ToolInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingPlanTest {

    /** What each tool really picks, as its spec says. */
    private val tools = mapOf(
        PdfTool.MERGE to ToolInput.PDFS,
        PdfTool.SPLIT to ToolInput.PDF,
        PdfTool.ORGANIZE to ToolInput.PDF,
        PdfTool.COMPRESS to ToolInput.PDF,
        PdfTool.PDF_TO_WORD to ToolInput.PDF,
        PdfTool.EDIT to ToolInput.PDF,
        PdfTool.FILL_FORMS to ToolInput.PDF,
        PdfTool.SIGN to ToolInput.PDF,
        PdfTool.WORD_TO_PDF to ToolInput.WORD,
        PdfTool.EXCEL_TO_PDF to ToolInput.EXCEL,
        PdfTool.POWERPOINT_TO_PDF to ToolInput.POWERPOINT,
        PdfTool.HTML_TO_PDF to ToolInput.HTML,
        PdfTool.MARKDOWN_READER to ToolInput.TEXT,
        PdfTool.IMAGE_TO_PDF to ToolInput.IMAGES,
        PdfTool.COMPRESS_IMAGE to ToolInput.IMAGES,
        PdfTool.RESIZE_IMAGE to ToolInput.IMAGES
    )

    private fun choose(vararg kinds: IncomingKind) = planFor(kinds.toList(), tools) as IncomingPlan.Choose

    @Test
    fun onePdfOffersWhatPeopleWantFirstAndTheRestBehind() {
        val plan = choose(IncomingKind.PDF)

        assertEquals(
            listOf(PdfTool.EDIT, PdfTool.SIGN, PdfTool.COMPRESS, PdfTool.PDF_TO_WORD),
            plan.first.map { (it as IncomingChoice.Tool).tool }
        )
        assertEquals(
            setOf(PdfTool.MERGE, PdfTool.SPLIT, PdfTool.ORGANIZE, PdfTool.FILL_FORMS),
            plan.more.map { (it as IncomingChoice.Tool).tool }.toSet()
        )
    }

    @Test
    fun severalPdfsGoStraightToMerge() {
        assertEquals(IncomingPlan.Run(PdfTool.MERGE), planFor(List(3) { IncomingKind.PDF }, tools))
    }

    @Test
    fun anOfficeFileGoesStraightToItsConverter() {
        assertEquals(IncomingPlan.Run(PdfTool.WORD_TO_PDF), planFor(listOf(IncomingKind.WORD), tools))
        assertEquals(IncomingPlan.Run(PdfTool.EXCEL_TO_PDF), planFor(listOf(IncomingKind.EXCEL), tools))
        assertEquals(IncomingPlan.Run(PdfTool.POWERPOINT_TO_PDF), planFor(listOf(IncomingKind.POWERPOINT), tools))
    }

    @Test
    fun aTextFileGoesStraightToTheReader() {
        assertEquals(IncomingPlan.Run(PdfTool.MARKDOWN_READER), planFor(listOf(IncomingKind.TEXT), tools))
        assertEquals(IncomingPlan.Unsupported, planFor(List(2) { IncomingKind.TEXT }, tools))
        assertEquals(IncomingKind.TEXT, incomingKind("application/octet-stream", "README.MD", "*/*"))
        assertEquals(IncomingKind.TEXT, incomingKind("text/markdown", "notes", null))
        assertEquals(IncomingKind.TEXT, incomingKind(null, null, "text/plain; charset=utf-8"))
        assertNull(incomingKind("text/html", "page.html", "text/html"))
    }

    @Test
    fun photosOfferTheSameHoweverMany() {
        val one = choose(IncomingKind.IMAGE)

        assertEquals(
            listOf(
                IncomingChoice.Tool(PdfTool.IMAGE_TO_PDF),
                IncomingChoice.ReadText,
                IncomingChoice.Tool(PdfTool.COMPRESS_IMAGE)
            ),
            one.first
        )
        assertEquals(one, choose(IncomingKind.IMAGE, IncomingKind.IMAGE))
    }

    @Test
    fun aToolThatIsNotOfferedIsNowhereInTheSheet() {
        val plan = planFor(listOf(IncomingKind.PDF), tools - PdfTool.PDF_TO_WORD) as IncomingPlan.Choose

        assertTrue((plan.first + plan.more).none { it == IncomingChoice.Tool(PdfTool.PDF_TO_WORD) })
    }

    @Test
    fun mixedUnknownAndMissingFilesAreRefused() {
        assertEquals(IncomingPlan.Unsupported, planFor(listOf(IncomingKind.PDF, IncomingKind.IMAGE), tools))
        assertEquals(IncomingPlan.Unsupported, planFor(listOf(IncomingKind.PDF, null), tools))
        assertEquals(IncomingPlan.Unsupported, planFor(listOf(null), tools))
        assertEquals(IncomingPlan.Unsupported, planFor(emptyList(), tools))
        assertEquals(IncomingPlan.Unsupported, planFor(List(2) { IncomingKind.WORD }, tools))
    }

    @Test
    fun aVagueProviderDoesNotHideWhatTheFileIs() {
        assertEquals(IncomingKind.PDF, incomingKind("application/octet-stream", "Lease.PDF", "*/*"))
        assertEquals(IncomingKind.PDF, incomingKind(null, null, MIME_PDF))
        assertEquals(IncomingKind.WORD, incomingKind("application/octet-stream", "file", MIME_DOCX))
        assertEquals(IncomingKind.IMAGE, incomingKind("IMAGE/JPEG; q=1", null, null))
        assertNull(incomingKind("video/mp4", "clip.mp4", "video/mp4"))
        assertNull(incomingKind(null, "pdf", null))
    }

    /** The provider names the file it holds; the sender only names the batch. */
    @Test
    fun theProviderWinsOverTheSender() {
        assertEquals(IncomingKind.IMAGE, incomingKind("image/png", "scan.png", MIME_PDF))
    }
}
