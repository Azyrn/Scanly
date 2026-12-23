/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.text

import android.content.Context
import android.util.Log
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.PdfiumRule
import com.skeler.scanely.core.pdftools.MIME_TEXT
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.isOutOfSpace
import com.skeler.scanely.core.pdftools.pdf2md.DocumentConverter
import com.skeler.scanely.core.pdftools.pdf2md.DocumentFormat
import com.skeler.scanely.core.pdftools.pdf2md.DocumentOptions
import com.skeler.scanely.core.pdftools.pdf2md.MdPage
import com.skeler.scanely.core.pdftools.pdf2md.PlainText
import com.skeler.scanely.core.pdftools.pdf2md.ScannedPages
import com.skeler.scanely.core.pdftools.pdf2md.StructuredTextJob
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.Writer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private const val TAG = "ExtractTextJob"

/** What Extract text writes: the words alone, or with their structure as Markdown or HTML. */
enum class TextFormat { TEXT, MARKDOWN, HTML }

/**
 * Copies a PDF's text layer into one UTF-8 .txt file, or hands Markdown and HTML to
 * [StructuredTextJob], which keeps the text's structure (and reads scans with OCR). The .txt holds
 * only the text the PDF already carries — no OCR — so it is instant; pages that are pictures of
 * text are counted and the note points the user at the OCR path instead of handing back a silently
 * incomplete file. Its pages are read and written one at a time, so a thousand-page book never sits
 * in memory whole.
 */
@Singleton
class ExtractTextJob @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val pageReader: PdfPageReader,
    private val workspace: ToolWorkspace,
    private val structured: StructuredTextJob,
    private val scans: ScannedPages
) {

    /**
     * [images]: Markdown and HTML only, the pictures in an images/ folder beside the file (one .zip).
     * [removeEdgeText]: Markdown and HTML only, see [DocumentOptions.removeEdgeText].
     */
    @Suppress("LongParameterList")
    suspend fun extract(
        document: ToolDocument,
        pageSeparators: Boolean,
        run: File,
        format: TextFormat = TextFormat.TEXT,
        images: Boolean = false,
        removeEdgeText: Boolean = false,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        if (format == TextFormat.TEXT) return plain(document, pageSeparators, run, onProgress)
        val target = if (format == TextFormat.HTML) DocumentFormat.HTML else DocumentFormat.MARKDOWN
        val options = DocumentOptions(pageSeparators, removeEdgeText)
        return structured.convert(document, target, options, images, run, onProgress)
    }

    private suspend fun plain(
        document: ToolDocument,
        pageSeparators: Boolean,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        workspace.requireSpace(document.pageCount.toLong() * TEXT_BYTES_PER_PAGE_ESTIMATE)

        val base = document.displayName.substringBeforeLast('.').ifBlank { document.displayName }
        val fileName = ToolWorkspace.safeFileName(base) + TEXT_EXTENSION
        val output = File(run, fileName)
        var delivered = false
        try {
            val tally = output.bufferedWriter(Charsets.UTF_8).use { writer ->
                LayoutPages(document, run).use { layouts ->
                    writePages(document, layouts, writer, pageSeparators, onProgress)
                }
            }
            coroutineContext.ensureActive()
            // An empty file with a note would pass for a result.
            if (tally.blank == document.pageCount) throw ToolException(ToolFailure.NothingFound)

            val toolOutput = ToolOutput(output, fileName, MIME_TEXT, output.length())
            delivered = true
            return ToolResult(listOf(toolOutput), document.sizeBytes, tally.notes())
        } catch (e: IOException) {
            Log.w(TAG, "writing the text file failed", e)
            throw ToolException(if (e.isOutOfSpace()) ToolFailure.LowStorage else ToolFailure.Failed(e.message), e)
        } finally {
            if (!delivered) output.delete()
        }
    }

    private class Tally {
        /** Pages with nothing written, and those of them where nothing was found: the rest are scans left unread. */
        var blank = 0
        var empty = 0
        var scanned = 0
        var limit: ToolNote? = null

        fun notes(): List<ToolNote> = buildList {
            if (scanned > 0) add(ToolNote(R.plurals.pdf_tool_extract_text_scanned_pages, scanned, plural = true))
            limit?.let(::add)
            if (empty > 0) add(ToolNote(R.plurals.pdf_tool_pdf_to_markdown_empty_pages, empty, plural = true))
        }
    }

    /** Writes every page's text, and counts the pages read from their picture and those with nothing to read. */
    private suspend fun writePages(
        document: ToolDocument,
        layouts: LayoutPages,
        writer: Writer,
        pageSeparators: Boolean,
        onProgress: (Float?) -> Unit
    ): Tally {
        val tally = Tally()
        pageReader.withPages(document.file, document.password) { pages ->
            for (index in 0 until document.pageCount) {
                coroutineContext.ensureActive()
                var text = pages.text(index)?.let(::clean)?.trim().orEmpty()
                val scan = if (text.length <= MAX_SCAN_TEXT) layouts.scan(index) else null
                if (scan != null) {
                    text = scan
                    tally.scanned++
                } else if (text.any(::isRightToLeft)) {
                    text = layouts.text(index) ?: text
                }
                if (text.isEmpty()) {
                    tally.blank++
                    if (!layouts.skipped(index)) tally.empty++
                }
                writePage(writer, index, text, pageSeparators)
                onProgress((index + 1f) / document.pageCount)
            }
        } ?: throw ToolException(ToolFailure.Damaged)
        tally.limit = layouts.limitNote()
        return tally
    }

    /**
     * A blank line between pages keeps paragraphs from running together across a page break; the
     * optional marker is for readers who need to cite a page. A page with no text still gets its
     * marker, so the numbering in the file never skips.
     */
    private fun writePage(writer: Writer, index: Int, text: String, separator: Boolean) {
        if (separator) {
            writer.write(context.getString(R.string.pdf_tool_extract_text_page_separator, index + 1))
            writer.write(LINE_BREAK)
        }
        if (text.isNotEmpty()) {
            writer.write(text)
            writer.write(LINE_BREAK)
        }
        writer.write(LINE_BREAK)
    }

    /**
     * pdfium ends lines with CRLF; a plain LF reads the same everywhere and is what editors expect. Where a
     * word is broken over two lines it writes the word whole, with a marker where the hyphen was.
     */
    private fun clean(text: String): String =
        text.replace("\r\n", LINE_BREAK).replace('\r', '\n').replace(BROKEN_WORD, "")

    private fun isRightToLeft(c: Char): Boolean = when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        else -> false
    }

    /** The document opened again, once a page needs it, for its layout: see [PlainText] and [ScannedPages]. */
    private inner class LayoutPages(private val document: ToolDocument, private val run: File) : AutoCloseable {
        private val scratch = File(run, "text-${System.nanoTime()}")
        private var opened = false
        private val allowance = scans.allowance()
        private var source: ExactPageSource? = null

        fun skipped(index: Int): Boolean = allowance.skipped(index)

        fun limitNote(): ToolNote? = allowance.note()

        fun text(index: Int): String? {
            val page = source()?.page(index) ?: return null
            return plain(DocumentConverter.layout(page), page.rules)
        }

        /** The page's text when part or all of it is a scan; null when what is typed is all there is. */
        suspend fun scan(index: Int): String? {
            val pages = source() ?: return null
            val page = pages.page(index) ?: return null
            return scans.read(pages, index, DocumentConverter.layout(page), allowance)?.let { plain(it, emptyList()) }
        }

        private fun plain(layout: ExactPageLayout, rules: List<PdfiumRule>): String? =
            PlainText.of(MdPage(layout, emptyList(), emptyList(), false, rules, null)).ifEmpty { null }

        private fun source(): ExactPageSource? {
            if (!opened) {
                opened = true
                scratch.mkdirs()
                source = ExactPageSource.open(context, document.file, document.password, scratch, structure = false)
            }
            return source
        }

        override fun close() {
            source?.close()
            scratch.deleteRecursively()
        }
    }

    private companion object {
        const val TEXT_EXTENSION = ".txt"
        const val LINE_BREAK = "\n"

        /** [ScannedPages.MAX_TYPED] letters, with the spaces between them. */
        const val MAX_SCAN_TEXT = ScannedPages.MAX_TYPED * 3 / 2
        val BROKEN_WORD = Regex("[\u0002\uFFFE]")

        /** A dense page of prose is 3–5 KB of UTF-8; this leaves room for non-Latin scripts. */
        const val TEXT_BYTES_PER_PAGE_ESTIMATE = 16L * 1024
    }
}
