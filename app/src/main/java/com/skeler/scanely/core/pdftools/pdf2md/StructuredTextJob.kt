/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import android.content.Context
import android.util.Log
import com.skeler.scanely.R
import com.skeler.scanely.core.ocr.paddle.PaddleLineReader
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.pdf2office.OfficePageSource
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageSource
import com.skeler.scanely.core.pdftools.pdf2office.exact.ScanTextLayout
import com.skeler.scanely.core.pdftools.pdf2office.produceOfficeFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

private const val TAG = "StructuredTextJob"
const val MIME_MARKDOWN = "text/markdown"
const val MIME_HTML = "text/html"
const val MIME_ZIP = "application/zip"

/**
 * A PDF's text with its structure — headings, paragraphs, lists, tables, code, links — as one
 * Markdown or HTML file ([DocumentConverter], the same code tools/hostconv runs on the desktop).
 * Offline: pages without a text layer are read with the bundled OCR models and marked in the file.
 * With [images], the pictures go in an images/ folder beside the text, both in one .zip.
 */
@Singleton
class StructuredTextJob @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val workspace: ToolWorkspace,
    private val source: OfficePageSource,
    private val reader: PaddleLineReader
) {

    @Suppress("CyclomaticComplexMethod")
    suspend fun convert(
        document: ToolDocument,
        format: DocumentFormat,
        options: DocumentOptions,
        images: Boolean,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        val text = if (format == DocumentFormat.HTML) ".html" else ".md"
        val (extension, mime) = when {
            images -> ".zip" to MIME_ZIP
            format == DocumentFormat.HTML -> text to MIME_HTML
            else -> text to MIME_MARKDOWN
        }
        val input = ToolJobInput(listOf(document), emptyList(), run, onProgress)
        return produceOfficeFile(workspace, input, extension, mime, "structured-text") { doc, output, scratch ->
            val pictures = File(scratch, IMAGES).takeIf { images }?.apply { mkdirs() }
            val tally = Tally()
            val converter = ExactPageSource.open(
                context,
                doc.file,
                doc.password,
                scratch,
                structure = true
            )?.use { pages ->
                read(doc, pages, options, pictures, tally, onProgress)
            } ?: throw ToolException(ToolFailure.Unreadable)
            coroutineContext.ensureActive()
            val title = doc.displayName.substringBeforeLast('.')
            if (pictures == null) {
                output.bufferedWriter(Charsets.UTF_8).use { converter.finish(it, format, title) }
            } else {
                zip(output, converter, format, title, text, pictures)
            }
            tally.notes(converter)
        }
    }

    private class Tally {
        var unreadable = 0

        fun notes(converter: DocumentConverter): List<ToolNote> = buildList {
            if (converter.ocrPages > 0) {
                add(
                    ToolNote(R.plurals.pdf_tool_pdf_to_markdown_ocr_pages, converter.ocrPages, plural = true)
                )
            }
            val empty = converter.emptyPages + unreadable
            if (empty > 0) add(ToolNote(R.plurals.pdf_tool_pdf_to_markdown_empty_pages, empty, plural = true))
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun read(
        document: ToolDocument,
        pages: ExactPageSource,
        options: DocumentOptions,
        pictures: File?,
        tally: Tally,
        onProgress: (Float?) -> Unit
    ): DocumentConverter {
        val converter = DocumentConverter(pages.outline(), options)
        for (index in 0 until document.pageCount) {
            coroutineContext.ensureActive()
            onProgress(index.toFloat() / document.pageCount)
            val page = pages.page(index)
            if (page == null) {
                tally.unreadable++
                continue
            }
            var layout = DocumentConverter.layout(page)
            var ocr = false
            if (layout.isEmpty) {
                recognise(pages, index, page.widthPt, page.heightPt)?.let {
                    layout = it
                    ocr = true
                }
            }
            val regions = if (MdStream.needsRegions(layout)) source.tableRegions(document, index) else null
            if (!ocr && regions != null && layout.unconfirmedTables) layout = DocumentConverter.layout(page, regions)
            // Without pictures in the output their boxes still matter: text drawn on them is a figure's label.
            val images = if (pictures != null) {
                pages.pictures(index, page.heightPt, pictures).map {
                    MdImage(it.xPt, it.yPt, it.xPt + it.widthPt, it.yPt + it.heightPt, "$IMAGES/${it.file.name}")
                }
            } else {
                pages.images(index).map {
                    MdImage(it.left, page.heightPt - it.top, it.right, page.heightPt - it.bottom, null)
                }
            }
            converter.add(
                MdPage(layout, pages.links(index), images, ocr, if (ocr) emptyList() else page.rules, regions)
            )
        }
        return converter
    }

    /** A page without a text layer read from its picture; null when nothing could be read. */
    private suspend fun recognise(
        pages: ExactPageSource,
        index: Int,
        widthPt: Float,
        heightPt: Float
    ): ExactPageLayout? =
        withContext(Dispatchers.Default) {
            val bitmap = pages.renderForOcr(index, widthPt, heightPt) ?: return@withContext null
            try {
                val lines = runCatching { reader.read(bitmap) }
                    .onFailure { Log.w(TAG, "No text read from page $index", it) }
                    .getOrNull()
                if (lines.isNullOrEmpty()) {
                    null
                } else {
                    ScanTextLayout.layout(
                        lines,
                        bitmap.width,
                        bitmap.height,
                        widthPt,
                        heightPt
                    )
                }
            } finally {
                bitmap.recycle()
            }
        }

    private fun zip(
        output: File,
        converter: DocumentConverter,
        format: DocumentFormat,
        title: String,
        extension: String,
        pictures: File
    ) {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(ToolWorkspace.safeFileName(title).ifBlank { "document" } + extension))
            val writer = zip.bufferedWriter(Charsets.UTF_8)
            converter.finish(writer, format, title)
            writer.flush()
            zip.closeEntry()
            pictures.listFiles().orEmpty().sortedBy { it.name }.forEach { file ->
                zip.putNextEntry(ZipEntry("$IMAGES/${file.name}"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private companion object {
        const val IMAGES = "images"
    }
}
