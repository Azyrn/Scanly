/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.stamp

import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import android.util.Log
import com.skeler.scanely.core.pdf.ScanExporter
import com.skeler.scanely.core.pdfeditor.engine.PageGeometry
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.QpdfEngine
import com.skeler.scanely.core.pdfeditor.engine.QpdfResult
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.isOutOfSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

private const val TAG = "StampPdf"

/** Whether a stamp is drawn on top of the page's content or beneath it. */
enum class StampLayer { OVER, UNDER }

/** A stamp page's size in whole points: PdfDocument only takes integers. */
data class StampSize(val widthPt: Int, val heightPt: Int) {
    companion object {
        fun of(geometry: PageGeometry) = StampSize(
            geometry.widthPt.roundToInt().coerceAtLeast(1),
            geometry.heightPt.roundToInt().coerceAtLeast(1)
        )
    }
}

/**
 * One stamping pass: the stamp PDF's pages ([sizes], in order) and which of them each document page
 * receives. [targets] pairs a 1-based document page with a 1-based stamp page, in ascending
 * document order; pages not listed are left alone. [draw] paints stamp page `index` (0-based) on a
 * top-left-origin canvas the size of [sizes]`[index]`.
 */
class StampPlan(
    val sizes: List<StampSize>,
    val targets: List<Pair<Int, Int>>,
    val draw: (canvas: Canvas, index: Int, size: StampSize) -> Unit
)

/**
 * Stamps a document by drawing the marks into a separate PDF with Android's PdfDocument and letting
 * qpdf lay its pages over (or under) the document's pages. The original content streams are never
 * rewritten, so text, vectors and images stay byte-for-byte what they were.
 *
 * Rotated pages need nothing here, and that is deliberate: pdfium reports a page's size as
 * displayed (/Rotate already applied), the stamp is drawn upright at that size, and qpdf places
 * each stamp with the destination's /Rotate undone, filling the page as the reader sees it.
 */
@Singleton
class StampRunner @Inject constructor(
    private val pageReader: PdfPageReader,
    private val qpdf: QpdfEngine,
    private val workspace: ToolWorkspace
) {

    /**
     * Runs one stamping pass on [document] into [ToolJobInput.run]. [plan] is built from the
     * document's displayed page sizes. Nothing is left in the run directory
     * on failure or cancellation.
     */
    suspend fun stamp(
        document: ToolDocument,
        input: ToolJobInput,
        suffix: String,
        label: String,
        layer: StampLayer,
        plan: (List<PageGeometry>) -> StampPlan
    ): ToolResult {
        val stampPlan = plan(geometries(document, label))
        require(stampPlan.sizes.isNotEmpty() && stampPlan.targets.isNotEmpty()) { "$label: nothing to stamp" }

        // The output is the input plus the stamp; qpdf's temporaries can briefly double it.
        workspace.requireSpace(document.sizeBytes * 2 + STAMP_BASE_BYTES + stampPlan.sizes.size * STAMP_PAGE_BYTES)

        val base = document.displayName.substringBeforeLast('.').ifBlank { document.displayName }
        val fileName = ToolWorkspace.safeFileName(base) + suffix + PDF_EXTENSION
        val output = File(input.run, fileName)
        val stamp = File(input.run, ".stamp-${System.nanoTime()}.pdf")
        var delivered = false
        try {
            writeStamp(stampPlan, stamp, input.onProgress)
            coroutineContext.ensureActive()
            applyStamp(document, stamp, output, layer, stampPlan, label) {
                input.onProgress(DRAW_PROGRESS_SHARE + it * (1 - DRAW_PROGRESS_SHARE))
            }
            delivered = true
            return ToolResult(
                listOf(ToolOutput(output, fileName, ScanExporter.PDF_MIME_TYPE, output.length(), document.password)),
                document.sizeBytes
            )
        } finally {
            stamp.delete()
            if (!delivered) output.delete()
        }
    }

    private suspend fun geometries(document: ToolDocument, label: String): List<PageGeometry> {
        val geometries = pageReader.pageGeometries(document.file, document.password)
        coroutineContext.ensureActive()
        if (geometries.isNullOrEmpty()) {
            Log.w(TAG, "$label: pdfium could not lay out the pages")
            throw ToolException(ToolFailure.Damaged)
        }
        return geometries
    }

    @Suppress("LongParameterList")
    private suspend fun applyStamp(
        document: ToolDocument,
        stamp: File,
        output: File,
        layer: StampLayer,
        plan: StampPlan,
        label: String,
        onProgress: (Float) -> Unit
    ) {
        val targets = plan.targets.map { (page, stampPage) -> page - 1 to stampPage - 1 }
        val under = layer == StampLayer.UNDER
        val result = qpdf.overlay(document.file, stamp, output, targets, under, document.password, onProgress)
        coroutineContext.ensureActive()
        failureOf(result, label)?.let { throw it }
        if (!output.isFile || output.length() == 0L) {
            Log.w(TAG, "$label reported success but wrote no output")
            throw ToolException(ToolFailure.Failed("$label wrote no output"))
        }
    }

    /**
     * PdfDocument keeps each finished page as a small recorded picture and only serialises on
     * writeTo, so a stamp of a few text runs costs a few kilobytes per page even at thousands of
     * pages; nothing here holds a rendered bitmap.
     */
    private suspend fun writeStamp(plan: StampPlan, stamp: File, onProgress: (Float?) -> Unit) {
        withContext(Dispatchers.Default) {
            val pdf = PdfDocument()
            try {
                plan.sizes.forEachIndexed { index, size ->
                    ensureActive()
                    val info = PdfDocument.PageInfo.Builder(size.widthPt, size.heightPt, index + 1).create()
                    val page = pdf.startPage(info)
                    plan.draw(page.canvas, index, size)
                    pdf.finishPage(page)
                    onProgress((index + 1).toFloat() / plan.sizes.size * DRAW_PROGRESS_SHARE)
                }
                withContext(Dispatchers.IO) {
                    try {
                        stamp.outputStream().buffered().use { pdf.writeTo(it) }
                    } catch (e: IOException) {
                        Log.w(TAG, "Writing the stamp failed", e)
                        throw ToolException(
                            if (e.isOutOfSpace()) ToolFailure.LowStorage else ToolFailure.Failed("stamp write"),
                            e
                        )
                    }
                }
            } finally {
                pdf.close()
            }
        }
    }

    /** The exception a non-Ok [result] maps to, or null when qpdf succeeded. */
    private fun failureOf(result: QpdfResult, label: String): ToolException? = when (result) {
        QpdfResult.Ok -> null
        QpdfResult.WrongPassword -> ToolException(ToolFailure.WrongPassword)
        is QpdfResult.Failed -> engineFailure(label, result.message)
        is QpdfResult.BadUsage -> engineFailure(label, result.message)
    }

    private fun engineFailure(label: String, message: String): ToolException {
        // qpdf messages name the file path and the failing object, never contents or passwords.
        Log.w(TAG, "$label failed: $message")
        return if (IOException(message).isOutOfSpace()) {
            ToolException(ToolFailure.LowStorage)
        } else {
            ToolException(ToolFailure.Failed(message))
        }
    }
}

private const val PDF_EXTENSION = ".pdf"

/** Drawing the stamp is the part with a known length; qpdf's pass after it is the rest. */
private const val DRAW_PROGRESS_SHARE = 0.6f

/** Room for the stamp PDF itself: an embedded font, maybe an image, and per-page records. */
private const val STAMP_BASE_BYTES = 16L * 1024 * 1024
private const val STAMP_PAGE_BYTES = 4L * 1024
