/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.core.graphics.createBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import io.legere.pdfiumandroid.PdfiumCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "PdfPageReader"

/** Document info dictionary, as shown before a metadata strip so the user sees what goes. */
data class PdfMetadata(
    val title: String,
    val author: String,
    val subject: String,
    val keywords: String,
    val creator: String,
    val producer: String,
    val creationDate: String,
    val modifiedDate: String
) {
    val entries: List<Pair<String, String>>
        get() = listOf(
            "Title" to title,
            "Author" to author,
            "Subject" to subject,
            "Keywords" to keywords,
            "Creator" to creator,
            "Producer" to producer,
            "Created" to creationDate,
            "Modified" to modifiedDate
        ).filter { it.second.isNotBlank() }
}

/** Where a page's own coordinates (from the bottom left, before it is cropped or turned) are on the page as shown. */
class PageTurn(private val origin: Offset, private val right: Offset, private val up: Offset) {
    fun shown(x: Float, y: Float): Offset = origin + right * x + up * y

    fun shown(left: Float, bottom: Float, right: Float, top: Float): Rect {
        val a = shown(left, bottom)
        val b = shown(right, top)
        return Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }
}

/**
 * Stops a pathological page stalling the editor. Not a judgement about which pages deserve text
 * tools: refusing a page silently disables retyping and text-snapped highlighting.
 *
 * Sized against real documents — a dense 9 pt A4 page is about five thousand characters, a legal
 * page with footnotes eight. Two native calls at this ceiling cost a few hundred ms, once per page.
 */
private const val MAX_SNAPSHOT_CHARS = 20_000

/**
 * The read half of the editor: page geometry, rasterisation and the text layer.
 *
 * Separate from the OCR path's `PdfRendererHelper`, which renders content URIs at OCR resolution
 * with the same bundled pdfium. The editor needs pdfium's text layer too: per-character boxes and
 * font sizes — the things text-anchored highlighting and cover-and-retype are built on.
 */
@Singleton
class PdfPageReader @Inject constructor(
    @param:ApplicationContext private val context: Context
) {

    private val core by lazy { PdfiumCore(context) }

    suspend fun pageCount(file: File, password: String = ""): Int? =
        withDocument(file, password) { it.getPageCount() }

    suspend fun pageGeometries(file: File, password: String = ""): List<PageGeometry>? =
        withDocument(file, password) { document ->
            (0 until document.getPageCount()).map { index ->
                document.openPage(index)?.use { page ->
                    PageGeometry(
                        page.getPageWidthPoint().toFloat(),
                        page.getPageHeightPoint().toFloat()
                    )
                } ?: return@withDocument null
            }
        }

    /**
     * [targetWidthPx] drives the render scale; height follows the page's aspect ratio. A bitmap for the
     * screen keeps to the usual [maxPixels]; one that is only saved may be as large as memory allows.
     */
    suspend fun renderPage(
        file: File,
        pageIndex: Int,
        targetWidthPx: Int,
        password: String = "",
        maxPixels: Double = MAX_RENDER_PIXELS
    ): Bitmap? = withDocument(file, password) { document ->
        draw(document, pageIndex, targetWidthPx, maxPixels)
    }

    /**
     * Keeps [file] open while [block] works through its pages. Opening it again for every page, as
     * the single-page calls do, reads the whole cross-reference table each time.
     */
    suspend fun <T> withPages(file: File, password: String = "", block: suspend (OpenPages) -> T): T? =
        withContext(Dispatchers.IO) {
            open(file, password)?.use { block(OpenPages(it.document)) }
        }

    /** An open document's pages. Valid only inside [withPages]. */
    inner class OpenPages internal constructor(private val document: io.legere.pdfiumandroid.PdfDocument) {
        fun render(pageIndex: Int, targetWidthPx: Int): Bitmap? = draw(document, pageIndex, targetWidthPx)

        /**
         * Fills [band] with the rows from [top] on of the page drawn as wide as [band] and [height] tall, so a
         * page too large to hold can be read a part at a time.
         */
        fun renderBand(pageIndex: Int, band: Bitmap, top: Int, height: Int): Boolean =
            document.openPage(pageIndex)?.use { page ->
                band.eraseColor(Color.WHITE)
                page.renderPageBitmap(band, 0, -top, band.width, height, renderAnnot = true, textMask = false)
            } != null

        /** The page's text; null on a page with no text layer. */
        fun text(pageIndex: Int): String? = document.openPage(pageIndex)?.use { page ->
            page.openTextPage().use { textPage ->
                val layer = PdfTextLayer(textPage, page.getPageHeightPoint().toFloat())
                if (layer.charCount <= 0) null else layer.textIn(0..layer.charCount - 1)
            }
        }
    }

    private fun draw(
        document: io.legere.pdfiumandroid.PdfDocument,
        pageIndex: Int,
        targetWidthPx: Int,
        maxPixels: Double = MAX_RENDER_PIXELS
    ): Bitmap? {
        if (pageIndex !in 0 until document.getPageCount()) return null

        return document.openPage(pageIndex)?.use { page ->
            val (width, height) = renderSize(
                targetWidthPx,
                page.getPageWidthPoint().toFloat(),
                page.getPageHeightPoint().toFloat(),
                maxPixels
            )

            createBitmap(width, height).apply {
                // Pages are transparent where nothing is drawn; without this, dark theme shows
                // through the paper.
                eraseColor(Color.WHITE)
                page.renderPageBitmap(
                    this,
                    0,
                    0,
                    width,
                    height,
                    renderAnnot = true,
                    // The mask path is for text-only renders and drops text anti-aliasing.
                    textMask = false
                )
            }
        }
    }

    /**
     * Opens the text layer for one page. The layer and its native handles are closed when [block]
     * returns, so nothing derived from it may outlive the call — copy out rects and strings.
     */
    suspend fun <T> withTextLayer(
        file: File,
        pageIndex: Int,
        password: String = "",
        block: (PdfTextLayer) -> T
    ): T? = withDocument(file, password) { document ->
        if (pageIndex !in 0 until document.getPageCount()) return@withDocument null

        document.openPage(pageIndex)?.use { page ->
            page.openTextPage().use { textPage ->
                block(PdfTextLayer(textPage, page.getPageHeightPoint().toFloat()))
            }
        }
    }

    suspend fun documentMeta(file: File, password: String = ""): PdfMetadata? =
        withDocument(file, password) { document ->
            document.getDocumentMeta().let {
                PdfMetadata(
                    title = it.title.orEmpty(),
                    author = it.author.orEmpty(),
                    subject = it.subject.orEmpty(),
                    keywords = it.keywords.orEmpty(),
                    creator = it.creator.orEmpty(),
                    producer = it.producer.orEmpty(),
                    creationDate = it.creationDate.orEmpty(),
                    modifiedDate = it.modDate.orEmpty()
                )
            }
        }

    /**
     * Copies the whole text layer out in one pass. Null on a page with no text — a photographed
     * page — which is the signal to fall back to free-form marking.
     */
    suspend fun textSnapshot(
        file: File,
        pageIndex: Int,
        password: String = ""
    ): PageTextSnapshot? = withTextLayer(file, pageIndex, password) { layer ->
        val count = layer.charCount
        if (count <= 0 || count > MAX_SNAPSHOT_CHARS) return@withTextLayer null

        val boxes = ArrayList<Rect>(count)
        val sizes = FloatArray(count)
        for (index in 0 until count) {
            boxes += layer.charBox(index) ?: Rect.Zero
            sizes[index] = layer.fontSizeAt(index)
        }
        PageTextSnapshot(boxes, sizes, layer.textIn(0..count - 1))
    }

    /**
     * The page's text alone, without the per-character geometry [textSnapshot] builds. Null on a
     * page with no text layer — a scanned image — which only OCR can read.
     */
    suspend fun plainText(file: File, pageIndex: Int, password: String = ""): String? =
        withTextLayer(file, pageIndex, password) { layer ->
            val count = layer.charCount
            if (count <= 0) null else layer.textIn(0..count - 1)
        }

    /** The page's characters, and where its own coordinates are on the page as shown; null when unreadable. */
    suspend fun print(file: File, pageIndex: Int, password: String = ""): Pair<List<PdfiumChar>, PageTurn>? {
        val turn = withDocument(file, password) { it.openPage(pageIndex)?.use(::turnOf) } ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { PdfiumLayer.open(context, file, password)?.use { it.readPage(pageIndex) } }
                .onFailure { Log.w(TAG, "Unreadable print", it) }
                .getOrNull()?.let { it.chars to turn }
        }
    }

    /** The part [box] of a page, in points of the page as shown, at [scale] pixels a point. */
    suspend fun renderPart(file: File, pageIndex: Int, password: String, box: Rect, scale: Float): Bitmap? =
        withDocument(file, password) { document ->
            document.openPage(pageIndex)?.use { page ->
                val width = (box.width * scale).roundToInt().coerceAtLeast(1)
                val height = (box.height * scale).roundToInt().coerceAtLeast(1)
                createBitmap(width, height).apply {
                    eraseColor(Color.WHITE)
                    page.renderPageBitmap(
                        this,
                        -(box.left * scale).roundToInt(),
                        -(box.top * scale).roundToInt(),
                        (page.getPageWidthPoint() * scale).roundToInt(),
                        (page.getPageHeightPoint() * scale).roundToInt(),
                        renderAnnot = false,
                        textMask = false
                    )
                }
            }
        }

    internal companion object {
        /**
         * Width and height of the bitmap for a page: [targetWidthPx] wide, unless the page is so
         * tall (a long receipt, a web capture) that the bitmap would pass [maxPixels] —
         * then both sides shrink together, keeping the page's shape. Callers scale by the bitmap's
         * own size, not the width they asked for.
         */
        fun renderSize(
            targetWidthPx: Int,
            pageWidthPt: Float,
            pageHeightPt: Float,
            maxPixels: Double = MAX_RENDER_PIXELS
        ): Pair<Int, Int> {
            val widthPt = pageWidthPt.coerceAtLeast(1f)
            val heightPt = pageHeightPt.coerceAtLeast(1f)
            var width = targetWidthPx.coerceAtLeast(1).toDouble()
            var height = width * heightPt / widthPt
            if (width * height > maxPixels) {
                val scale = sqrt(maxPixels / (width * height))
                width *= scale
                height *= scale
            }
            return width.roundToInt().coerceAtLeast(1) to height.roundToInt().coerceAtLeast(1)
        }

        /**
         * 64 MB at 4 bytes a pixel: under the 100 MB Android refuses to draw ("Canvas: trying to
         * draw too large bitmap") and the size PDF to JPG already caps a page at.
         */
        private const val MAX_RENDER_PIXELS = 16_000_000.0
        private const val TURN_UNITS = 100
        private const val TURN_REACH = 500f
    }

    private suspend fun <T> withDocument(
        file: File,
        password: String,
        block: (io.legere.pdfiumandroid.PdfDocument) -> T?
    ): T? = withContext(Dispatchers.IO) {
        try {
            open(file, password)?.use { block(it.document) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read ${file.name}", e)
            null
        }
    }

    private fun turnOf(page: io.legere.pdfiumandroid.PdfPage): PageTurn {
        // The points come back as whole numbers, so they are asked for on a page many times as large.
        val width = page.getPageWidthPoint() * TURN_UNITS
        val height = page.getPageHeightPoint() * TURN_UNITS
        fun shown(x: Double, y: Double) = page.mapPageCoordsToDevice(0, 0, width, height, 0, x, y)
            .let { Offset(it.x.toFloat() / TURN_UNITS, it.y.toFloat() / TURN_UNITS) }
        val origin = shown(0.0, 0.0)
        val reach = TURN_REACH.toDouble()
        return PageTurn(origin, (shown(reach, 0.0) - origin) / TURN_REACH, (shown(0.0, reach) - origin) / TURN_REACH)
    }

    /** An open document with the descriptor it reads from. */
    private class OpenFile(
        val document: io.legere.pdfiumandroid.PdfDocument,
        private val descriptor: ParcelFileDescriptor
    ) : AutoCloseable {
        override fun close() {
            document.close()
            runCatching { descriptor.close() }
        }
    }

    /** Null when the file or its password is wrong. */
    private fun open(file: File, password: String): OpenFile? {
        var descriptor: ParcelFileDescriptor? = null
        return try {
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val document = if (password.isEmpty()) {
                core.newDocument(descriptor)
            } else {
                core.newDocument(descriptor, password)
            }
            OpenFile(document, descriptor)
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w(TAG, "Could not open ${file.name}", e)
            runCatching { descriptor?.close() }
            null
        }
    }
}
