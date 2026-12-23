/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

import android.content.Context
import android.util.Log
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import com.skeler.scanely.core.pdftools.MIME_PDF
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.isOutOfSpace
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "HtmlToPdfJob"

/** The result the tool screen shows, and the render's measurements for the fidelity harness. */
data class HtmlToPdfOutcome(
    val result: ToolResult,
    val report: HtmlRenderReport,
    val paged: PagedChecks = PagedChecks()
)

/** What the CSS Paged Media layer did, checked against the delivered PDF (counts; -1 = not applicable). */
data class PagedChecks(
    val bookmarks: Int = -1,
    val footnotes: Int = -1,
    val footnotesOnCallPage: Int = -1,
    val runningStringsStamped: Boolean = false,
    val runningElementsStamped: Boolean = false
)

/**
 * HTML to PDF, on the phone and offline: the page (a picked .html, a .zip of a page and its files,
 * an .mhtml archive, or pasted markup) is loaded in an offscreen WebView whose every request is
 * answered from the picked file or the app's fonts, then printed with WebView's own print path, so
 * the PDF keeps real, selectable text, embedded fonts and the page's print styles.
 */
@Singleton
class HtmlToPdfJob @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val workspace: ToolWorkspace,
    private val renderer: HtmlRenderer,
    private val pageReader: PdfPageReader,
    private val qpdf: QpdfEngine
) {

    /** [slowResourcesMs] is for the harness's readiness fixture only. */
    suspend fun convert(input: ToolJobInput, options: HtmlToPdfOptions, slowResourcesMs: Long = 0): HtmlToPdfOutcome {
        val pasted = options.pastedHtml?.takeIf { it.isNotBlank() }
        val source = input.files.firstOrNull()
        val inputBytes = source?.sizeBytes ?: pasted?.length?.toLong() ?: nothingToConvert()
        // Unpacked archives and the PDF itself; a printed page rarely outweighs its pictures.
        workspace.requireSpace(inputBytes * SPACE_FACTOR + SPACE_FLOOR_BYTES)
        input.onProgress(null)
        val work = File(input.run, "html-${System.nanoTime()}")
        val output = File(input.run, ToolWorkspace.safeFileName(baseName(pasted, source?.displayName)) + PDF_EXTENSION)
        var delivered = false
        try {
            val prepared = prepare(source?.file, source?.displayName, pasted, work)
            currentCoroutineContext().ensureActive()
            val (report, paged) = print(prepared, options, output, slowResourcesMs)
            val result = ToolResult(
                outputs = listOf(ToolOutput(output, output.name, MIME_PDF, output.length())),
                inputBytes = inputBytes,
                notes = notes(report, prepared.kind)
            )
            delivered = true
            return HtmlToPdfOutcome(result, report, paged)
        } catch (e: IOException) {
            Log.w(TAG, "HTML to PDF failed writing (${e.javaClass.simpleName})")
            val failure = if (e.isOutOfSpace()) ToolFailure.LowStorage else ToolFailure.Failed(e.javaClass.simpleName)
            throw ToolException(failure, e)
        } finally {
            withContext(Dispatchers.IO) { work.deleteRecursively() }
            if (!delivered) output.delete()
        }
    }

    private fun nothingToConvert(): Nothing = throw ToolException(ToolFailure.Failed("nothing to convert"))

    /** The picked file's name, or a fixed one for pasted markup. */
    private fun baseName(pasted: String?, displayName: String?): String =
        if (pasted != null || displayName == null) {
            PASTED_BASE_NAME
        } else {
            displayName.substringBeforeLast(
                '.'
            ).ifBlank { displayName }
        }

    /** Renders and prints [prepared] into [output], which must then open with a page or more. */
    private suspend fun print(
        prepared: PreparedHtml,
        options: HtmlToPdfOptions,
        output: File,
        slowMs: Long
    ): Pair<HtmlRenderReport, PagedChecks> {
        val assets = AssetSource { path -> runCatching { context.assets.open(path) }.getOrNull() }
        val server = HtmlServer(prepared.site, assets, slowMs)
        val report = renderer.render(server, prepared.site.entryUrl, options, output, ::pageTexts)
        currentCoroutineContext().ensureActive()
        val pages = pageReader.pageCount(output) ?: 0
        if (pages <= 0) throw ToolException(ToolFailure.BrokenOutput("printed pdf does not open"))
        nameEmoji(output, pages)
        val checks = finishPaged(output, pages, report)
        Log.w(
            TAG,
            "Printed $pages pages from ${prepared.kind}; ${report.blocked.size} blocked, ${report.missing.size} missing"
        )
        return report to checks
    }

    /** An extra, like the ones below: a print it can't improve is delivered as it is. */
    private suspend fun nameEmoji(output: File, pages: Int) {
        val named = File(output.parentFile, output.nameWithoutExtension + ".named.pdf")
        try {
            if (qpdf.nameEmoji(output, named) && pageReader.pageCount(named) == pages) {
                withContext(Dispatchers.IO) { named.copyTo(output, overwrite = true) }
            }
        } finally {
            withContext(Dispatchers.IO) { named.delete() }
        }
    }

    /** Running strings stamped, footnotes checked, bookmarks added: all on the delivered file. */
    private suspend fun finishPaged(output: File, pages: Int, report: HtmlRenderReport): PagedChecks {
        val stamped = stampOverlay(output, report.runningStrings, pages)
        val elementsStamped = stampOverlay(output, report.runningElements, pages)
        val needTexts = report.headings.isNotEmpty() || report.footnotes != null
        val texts = if (needTexts) pageTexts(output, pages) else emptyList()
        val onCallPage = report.footnotes?.verified(texts)
        report.footnotes?.let {
            Log.w(TAG, "Footnotes: ${it.notes} found, ${it.placed} placed, $onCallPage on their call's page")
        }
        val bookmarks = addBookmarks(output, pages, report.headings, texts)
        return PagedChecks(bookmarks, report.footnotes?.notes ?: -1, onCallPage ?: -1, stamped, elementsStamped)
    }

    private suspend fun pageTexts(file: File, pages: Int): List<String> =
        (0 until pages).map { pageReader.plainText(file, it).orEmpty() }

    /**
     * Running strings and elements are extras too: an overlay print that can't be stamped leaves
     * the print delivered without it.
     */
    private suspend fun stampOverlay(output: File, strings: File?, pages: Int): Boolean {
        if (strings == null) return false
        val stamped = File(output.parentFile, output.nameWithoutExtension + ".stamped.pdf")
        try {
            val result = qpdf.overlay(output, strings, stamped, List(pages) { it to it })
            val ok = result == QpdfResult.Ok && pageReader.pageCount(stamped) == pages
            if (ok) withContext(Dispatchers.IO) { stamped.copyTo(output, overwrite = true) }
            Log.w(TAG, "Overlay ${strings.name} stamped=$ok")
            return ok
        } finally {
            withContext(Dispatchers.IO) {
                strings.delete()
                stamped.delete()
            }
        }
    }

    /**
     * Bookmarks are an extra: a file they can't be added to is delivered as printed. Returns the
     * number written, or -1 when the page has no headings.
     */
    private suspend fun addBookmarks(
        output: File,
        pages: Int,
        headings: List<OutlineHeading>,
        texts: List<String>
    ): Int {
        if (headings.isEmpty()) return -1
        val entries = PdfOutline.place(headings, texts)
        val written = withContext(Dispatchers.IO) { PdfOutline.write(output, entries) }
        if (written && (pageReader.pageCount(output) ?: 0) != pages) {
            throw ToolException(ToolFailure.BrokenOutput("bookmarks broke the pdf"))
        }
        Log.w(TAG, "Bookmarks: ${entries.size} of ${headings.size} headings placed, written=$written")
        return if (written) entries.size else 0
    }

    /** A zip or archive that can't be read safely, or holds no page, is damaged input. */
    private suspend fun prepare(file: File?, displayName: String?, pasted: String?, work: File): PreparedHtml =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            try {
                HtmlInputs.prepare(file, displayName ?: PASTED_BASE_NAME, pasted, work) { job.ensureActive() }
            } catch (e: HtmlInputException) {
                Log.w(TAG, "HTML input refused: ${e.message}")
                throw ToolException(ToolFailure.Damaged, e)
            }
        }

    private fun notes(report: HtmlRenderReport, kind: HtmlInputKind): List<ToolNote> = buildList {
        val skipped = report.blocked.size + report.navigationsBlocked.size
        if (skipped > 0) add(ToolNote(R.plurals.pdf_tool_html_to_pdf_note_blocked, skipped, plural = true))
        if (report.missing.isNotEmpty()) {
            val res = if (kind == HtmlInputKind.ZIP || kind == HtmlInputKind.MHTML) {
                R.plurals.pdf_tool_html_to_pdf_note_missing_archive
            } else {
                R.plurals.pdf_tool_html_to_pdf_note_missing
            }
            add(ToolNote(res, report.missing.size, plural = true))
        }
        val unsettled = setOf(RenderIssue.LOAD_TIMEOUT, RenderIssue.PREPARE_TIMEOUT, RenderIssue.SETTLE_TIMEOUT)
        if (report.issues.any { it in unsettled }) add(ToolNote(R.string.pdf_tool_html_to_pdf_note_slow))
        if (RenderIssue.ONE_PAGE_TOO_LONG in report.issues) add(ToolNote(R.string.pdf_tool_html_to_pdf_note_too_long))
    }

    private companion object {
        const val PDF_EXTENSION = ".pdf"
        const val PASTED_BASE_NAME = "pasted-html"
        const val SPACE_FACTOR = 4L
        const val SPACE_FLOOR_BYTES = 8L * 1024 * 1024
    }
}
