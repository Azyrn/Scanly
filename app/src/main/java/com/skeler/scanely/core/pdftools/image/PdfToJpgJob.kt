/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.image

import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.createBitmap
import com.skeler.scanely.R
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdfeditor.engine.Qpdf
import com.skeler.scanely.core.pdftools.MIME_JPEG
import com.skeler.scanely.core.pdftools.MIME_PNG
import com.skeler.scanely.core.pdftools.ToolDocument
import com.skeler.scanely.core.pdftools.ToolException
import com.skeler.scanely.core.pdftools.ToolFailure
import com.skeler.scanely.core.pdftools.ToolNote
import com.skeler.scanely.core.pdftools.ToolOutput
import com.skeler.scanely.core.pdftools.ToolResult
import com.skeler.scanely.core.pdftools.ToolWorkspace
import com.skeler.scanely.core.pdftools.imagetools.ImageCodec
import com.skeler.scanely.core.pdftools.isOutOfSpace
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAG = "PdfToJpgJob"

/** Render resolution; 150 dpi reads well on a phone, 300 dpi is print quality. */
enum class JpgQuality(val dpi: Int) { NORMAL(150), HIGH(300) }

/**
 * PDF → pictures, two ways: render each page as a JPEG, or pull out the images embedded in the
 * file at their original quality. Both write one file per page/image into the run directory and
 * delete everything they wrote if they fail or are cancelled.
 */
@Singleton
class PdfToJpgJob internal constructor(
    private val pageReader: PdfPageReader,
    private val workspace: ToolWorkspace,
    /** The most pixels an extracted image may have in memory now; see [ImageCodec.maxPixels]. */
    private val maxPixels: () -> Long
) {
    @Inject
    constructor(pageReader: PdfPageReader, workspace: ToolWorkspace, codec: ImageCodec) :
        this(pageReader, workspace, { codec.maxPixels })

    /**
     * pdfium draws one page at a time while the pages before are being encoded, on as many threads
     * as [ENCODERS]; the bitmaps alive at once are bounded by [MAX_LIVE_PIXELS], so memory stays
     * flat whatever the document's length. The pixel cap is what keeps a poster-sized
     * page from asking for a bitmap bigger than the heap.
     */
    @OptIn(DelicateCoroutinesApi::class)
    suspend fun pagesToJpg(
        document: ToolDocument,
        quality: JpgQuality,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        val geometries = pageReader.pageGeometries(document.file, document.password)
            ?: throw ToolException(ToolFailure.Damaged)
        coroutineContext.ensureActive()

        val base = baseName(document.displayName)
        val digits = maxOf(MIN_INDEX_DIGITS, geometries.size.toString().length)
        val names = geometries.indices.map { "${base}_page-${(it + 1).toString().padStart(digits, '0')}.jpg" }
        val sizes = geometries.map { renderSize(it.widthPt, it.heightPt, quality.dpi) }
        val largest = sizes.maxOf { (width, height) -> width.toLong() * height }
        val live = Semaphore((MAX_LIVE_PIXELS / largest).toInt().coerceIn(1, ENCODERS + 1))
        var delivered = false
        try {
            pageReader.withPages(document.file, document.password) { pages ->
                coroutineScope {
                    names.forEachIndexed { index, name ->
                        live.acquire()
                        ensureActive()
                        onProgress(index.toFloat() / names.size)
                        val bitmap = drawPage(pages, index, sizes[index])
                        // Not cancellable before it starts: the bitmap must be recycled either way.
                        launch(start = CoroutineStart.ATOMIC) {
                            try {
                                writeJpeg(bitmap, File(run, name))
                            } finally {
                                bitmap.recycle()
                                live.release()
                            }
                        }
                    }
                }
            } ?: throw ToolException(ToolFailure.Damaged)
            coroutineContext.ensureActive()
            onProgress(1f)
            delivered = true
            val outputs = names.map { name -> File(run, name).let { ToolOutput(it, name, MIME_JPEG, it.length()) } }
            return ToolResult(outputs, document.sizeBytes)
        } finally {
            if (!delivered) names.forEach { File(run, it).delete() }
        }
    }

    private fun drawPage(pages: PdfPageReader.OpenPages, index: Int, size: Pair<Int, Int>): Bitmap {
        val (width, height) = size
        workspace.requireSpace(width.toLong() * height / JPEG_BYTES_PER_PIXEL_DIVISOR)
        return pages.render(index, width)
            ?: throw ToolException(ToolFailure.Failed("render failed on page ${index + 1}"))
    }

    /**
     * Saves every image the document embeds, each once even when it repeats on every page. JPEGs
     * come out byte-identical; plain RGB and grey images come out as PNG; anything else (CMYK,
     * indexed, JPEG 2000, fax) is drawn by pdfium at its own size, or smaller when that would not fit in
     * memory. What was made smaller, and what even pdfium can't read, is counted in a note.
     *
     * qpdf does the reading in page chunks, which is where cancellation and progress land: the
     * native call itself can't be interrupted.
     */
    suspend fun extractImages(
        document: ToolDocument,
        run: File,
        onProgress: (Float?) -> Unit
    ): ToolResult {
        val base = baseName(document.displayName)
        val scratch = File(run, "extract-${System.nanoTime()}").apply { mkdirs() }
        val outputs = mutableListOf<ToolOutput>()
        val seen = LongArrayList()
        val tally = Tally()
        var delivered = false
        try {
            var first = 0
            while (first < document.pageCount) {
                coroutineContext.ensureActive()
                onProgress(first.toFloat() / document.pageCount)
                // Extracted images are at most the document's own bytes, plus the PNG wrapping.
                workspace.requireSpace(document.sizeBytes * 2)

                val end = minOf(first + PAGES_PER_CHUNK, document.pageCount)
                val chunk = extractChunk(document, scratch, first, end, seen)
                tally.skipped += chunk.skipped
                for (image in chunk.images) {
                    coroutineContext.ensureActive()
                    val saved = save(image, run, base, outputs.size + 1, tally)
                    if (saved == null) tally.skipped++ else outputs += saved
                }
                first = end
            }
            coroutineContext.ensureActive()
            if (outputs.isEmpty()) throw ToolException(ToolFailure.NothingFound)
            onProgress(1f)
            delivered = true
            return ToolResult(outputs, document.sizeBytes, tally.notes())
        } finally {
            scratch.deleteRecursively()
            if (!delivered) outputs.forEach { it.file.delete() }
        }
    }

    private class Tally(var skipped: Int = 0, var shrunk: Int = 0) {
        fun notes(): List<ToolNote> = buildList {
            if (shrunk > 0) add(ToolNote(R.string.pdf_tool_pictures_shrunk, shrunk))
            if (skipped > 0) add(ToolNote(R.plurals.pdf_tool_jpg_images_skipped, skipped, plural = true))
        }
    }

    private suspend fun extractChunk(
        document: ToolDocument,
        scratch: File,
        first: Int,
        end: Int,
        seen: LongArrayList
    ): ExtractedChunk = withContext(Dispatchers.IO) {
        val json = Qpdf.nativeExtractImages(
            document.file.absolutePath,
            document.password,
            scratch.absolutePath,
            first,
            end,
            seen.toArray(),
            maxPixels()
        ) ?: throw engineFailure(Qpdf.nativeLastError())
        try {
            parseChunk(JSONObject(json), seen)
        } catch (e: JSONException) {
            throw ToolException(ToolFailure.Failed("unreadable extract answer"), e)
        }
    }

    private fun parseChunk(json: JSONObject, seen: LongArrayList): ExtractedChunk {
        val ids = json.getJSONArray("ids")
        for (i in 0 until ids.length()) seen += ids.getLong(i)
        val images = json.getJSONArray("images")
        val list = (0 until images.length()).map { i ->
            val image = images.getJSONObject(i)
            ExtractedImage(
                file = File(image.getString("path")),
                kind = image.getString("kind"),
                isPhoto = image.optBoolean("photo"),
                width = image.optInt("w"),
                height = image.optInt("h"),
                components = image.optInt("comps")
            )
        }
        return ExtractedChunk(list, json.getInt("skipped"))
    }

    /** Moves a JPEG into place as-is, wraps raw samples into a PNG, or draws the image; null when that fails. */
    private suspend fun save(image: ExtractedImage, run: File, base: String, number: Int, tally: Tally): ToolOutput? =
        withContext(Dispatchers.IO) {
            val stem = "${base}_image-${number.toString().padStart(MIN_INDEX_DIGITS, '0')}"
            if (image.kind == KIND_PAGE) return@withContext draw(image, run, stem, tally)
            if (image.kind == KIND_JPEG) {
                val name = "$stem.jpg"
                val target = File(run, name)
                if (!image.file.renameTo(target)) {
                    image.file.copyTo(target, overwrite = true)
                    image.file.delete()
                }
                ToolOutput(target, name, MIME_JPEG, target.length())
            } else {
                val name = "$stem.png"
                val target = File(run, name)
                try {
                    writePng(image, target)
                } finally {
                    image.file.delete()
                }
                ToolOutput(target, name, MIME_PNG, target.length())
            }
        }

    /** The one-page PDF qpdf wrapped the image in, drawn pixel for pixel if it fits; a photo as JPEG, the rest as PNG. */
    private suspend fun draw(image: ExtractedImage, run: File, stem: String, tally: Tally): ToolOutput? {
        val bitmap = try {
            render(image)
        } finally {
            image.file.delete()
        } ?: return null
        if (bitmap.width < image.width) tally.shrunk++
        val name = stem + if (image.isPhoto) ".jpg" else ".png"
        val target = File(run, name)
        try {
            if (image.isPhoto) {
                writeCompressed(bitmap, target, Bitmap.CompressFormat.JPEG, JPEG_QUALITY_IMAGE)
            } else {
                writeCompressed(bitmap, target, Bitmap.CompressFormat.PNG, PNG_QUALITY_IGNORED)
            }
        } finally {
            bitmap.recycle()
        }
        return ToolOutput(target, name, if (image.isPhoto) MIME_JPEG else MIME_PNG, target.length())
    }

    private suspend fun render(image: ExtractedImage): Bitmap? = try {
        pageReader.renderPage(image.file, 0, image.width, maxPixels = maxPixels().toDouble())
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "No memory for an image at its own size", e)
        pageReader.renderPage(image.file, 0, image.width)
    }

    /** Row by row, so the raw samples are never held alongside the bitmap. */
    private fun writePng(image: ExtractedImage, target: File) {
        val width = image.width
        val height = image.height
        val components = image.components
        val supported = components == 1 || components == RGB_COMPONENTS
        if (width <= 0 || height <= 0 || !supported) {
            throw ToolException(ToolFailure.Failed("bad raw image header"))
        }
        val bitmap = try {
            createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (e: OutOfMemoryError) {
            throw ToolException(ToolFailure.Failed("image too large for memory"), e)
        }
        try {
            val rowBytes = ByteArray(width * components)
            val rowPixels = IntArray(width)
            image.file.inputStream().buffered().use { input ->
                for (y in 0 until height) {
                    readFully(input, rowBytes)
                    unpackRow(rowBytes, rowPixels, components)
                    bitmap.setPixels(rowPixels, 0, width, 0, y, width, 1)
                }
            }
            writeCompressed(bitmap, target, Bitmap.CompressFormat.PNG, PNG_QUALITY_IGNORED)
        } finally {
            bitmap.recycle()
        }
    }

    /** Turns one row of gray or RGB samples into opaque ARGB pixels. */
    private fun unpackRow(rowBytes: ByteArray, rowPixels: IntArray, components: Int) {
        for (x in rowPixels.indices) {
            rowPixels[x] = if (components == 1) {
                val g = rowBytes[x].toInt() and BYTE_MASK
                OPAQUE or (g shl RED_SHIFT) or (g shl GREEN_SHIFT) or g
            } else {
                val o = x * RGB_COMPONENTS
                OPAQUE or
                    ((rowBytes[o].toInt() and BYTE_MASK) shl RED_SHIFT) or
                    ((rowBytes[o + 1].toInt() and BYTE_MASK) shl GREEN_SHIFT) or
                    (rowBytes[o + 2].toInt() and BYTE_MASK)
            }
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) throw ToolException(ToolFailure.Failed("raw image shorter than declared"))
            offset += read
        }
    }

    private fun writeJpeg(bitmap: Bitmap, file: File) =
        writeCompressed(bitmap, file, Bitmap.CompressFormat.JPEG, JPEG_QUALITY)

    private fun writeCompressed(bitmap: Bitmap, file: File, format: Bitmap.CompressFormat, quality: Int) {
        val ok = try {
            file.outputStream().buffered().use { bitmap.compress(format, quality, it) }
        } catch (e: IOException) {
            file.delete()
            Log.w(TAG, "Writing an image failed", e)
            throw ToolException(if (e.isOutOfSpace()) ToolFailure.LowStorage else ToolFailure.Failed(e.message), e)
        }
        if (!ok) {
            file.delete()
            throw ToolException(ToolFailure.Failed("image encoder refused the bitmap"))
        }
    }

    /** qpdf names the failing file and object, never content; a full disk is the user's to fix. */
    private fun engineFailure(message: String): ToolException {
        Log.w(TAG, "extract failed: $message")
        return if (IOException(message).isOutOfSpace()) {
            ToolException(ToolFailure.LowStorage)
        } else {
            ToolException(ToolFailure.Failed(message))
        }
    }

    private class ExtractedImage(
        val file: File,
        val kind: String,
        val isPhoto: Boolean,
        val width: Int,
        val height: Int,
        val components: Int
    )

    private class ExtractedChunk(val images: List<ExtractedImage>, val skipped: Int)

    /** Grows without boxing; a document can reference thousands of images. */
    private class LongArrayList {
        private var values = LongArray(INITIAL_IDS)
        private var size = 0

        operator fun plusAssign(value: Long) {
            if (size == values.size) values = values.copyOf(size * 2)
            values[size++] = value
        }

        fun toArray(): LongArray = values.copyOf(size)
    }

    internal companion object {
        /**
         * Width and height in pixels for a page at [dpi], capped by edge and by area. Width alone
         * is capped at [MAX_EDGE_PX]; the area cap then shrinks both sides for tall pages, whose
         * height the width cap doesn't bound.
         */
        fun renderSize(widthPt: Float, heightPt: Float, dpi: Int): Pair<Int, Int> {
            val w = widthPt.coerceAtLeast(1f)
            val h = heightPt.coerceAtLeast(1f)
            var width = (w * dpi / POINTS_PER_INCH).coerceAtMost(MAX_EDGE_PX.toFloat())
            var height = width * h / w
            if (width * height > MAX_RENDER_PIXELS) {
                val scale = sqrt(MAX_RENDER_PIXELS / (width * height))
                width *= scale
                height *= scale
            }
            return width.roundToInt().coerceAtLeast(1) to height.roundToInt().coerceAtLeast(1)
        }

        fun baseName(displayName: String): String =
            ToolWorkspace.safeFileName(displayName.substringBeforeLast('.').ifBlank { displayName })
    }
}

private const val POINTS_PER_INCH = 72f
private const val MAX_EDGE_PX = 4000

/** 16 MP: a 64 MB ARGB bitmap, the most one page may take. */
private const val MAX_RENDER_PIXELS = 16_000_000f

private const val KIND_JPEG = "jpeg"
private const val KIND_PAGE = "page"

private const val JPEG_QUALITY = 90

/** An image being saved for its own sake, already lossy once. */
private const val JPEG_QUALITY_IMAGE = 95

/** Encoding a page takes about as long as drawing it, more on slow cores. */
private const val ENCODERS = 3

/** 32 MP at 4 bytes: two of the largest pages, or a few ordinary ones, at once. */
private const val MAX_LIVE_PIXELS = 32_000_000L
private const val PNG_QUALITY_IGNORED = 100

/** A quality-90 JPEG of a page rarely tops a quarter byte per pixel; half a byte leaves headroom. */
private const val JPEG_BYTES_PER_PIXEL_DIVISOR = 2
private const val MIN_INDEX_DIGITS = 3
private const val PAGES_PER_CHUNK = 20
private const val INITIAL_IDS = 64

private const val RGB_COMPONENTS = 3
private const val BYTE_MASK = 0xFF
private const val OPAQUE = -0x1000000
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
