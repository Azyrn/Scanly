/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.imagetools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.graphics.createBitmap
import com.skeler.scanely.core.pdfeditor.engine.PdfPageReader
import com.skeler.scanely.core.pdftools.ImportedFile
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.math.min

private const val TAG = "TiffPages"

/**
 * TIFF, which scanners and fax servers write and Android cannot read. Each page becomes a PNG, so the
 * image tools need to know nothing about it: [expand] puts the pages in the file's place. Reads baseline
 * files plus LZW, Deflate, JPEG, tiles and the fax encodings; a page in any other form leaves the file as
 * it was, for the tool to report as unreadable.
 */
class TiffPages(private val context: Context, private val maxPixels: Long) {

    /** [shrunk]: those of [files] drawn smaller than they are in the TIFF, to fit in memory. */
    class Expanded(val files: List<ImportedFile>, val shrunk: Set<File>)

    private val shrunk = HashSet<File>()

    /** [files] with every readable TIFF replaced by its pages, written into [scratch]. */
    suspend fun expand(files: List<ImportedFile>, scratch: File): Expanded {
        val all = files.flatMapIndexed { index, file ->
            if (isTiff(file.file)) pages(file, scratch, index) else listOf(file)
        }
        return Expanded(all, shrunk.intersect(all.map { it.file }.toSet()))
    }

    private fun isTiff(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(MAGIC_BYTES)
            input.read(head) == MAGIC_BYTES && (head.contentEquals(LITTLE) || head.contentEquals(BIG))
        }
    }.getOrDefault(false)

    private suspend fun pages(source: ImportedFile, scratch: File, index: Int): List<ImportedFile> {
        scratch.mkdirs()
        val base = source.displayName.substringBeforeLast('.').ifBlank { source.displayName }
        val written = ArrayList<File>()
        try {
            RandomAccessFile(source.file, "r").use { input ->
                for (page in TiffDirectory.readAll(input)) {
                    coroutineContext.ensureActive()
                    val decoder = TiffDecoder(input, page, maxPixels) { strip, rows -> fax(strip, scratch, rows) }
                    val file = File(scratch, "tiff-$index-${written.size}.png")
                    save(decoder.decode(), file)
                    written += file
                    if (decoder.shrink > 1) shrunk += file
                }
            }
        } catch (e: TiffException) {
            Log.w(TAG, "A TIFF could not be read", e)
            written.clear()
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "A TIFF page is too large to decode", e)
            written.clear()
        }
        if (written.isEmpty()) return listOf(source)
        val digits = written.size.toString().length
        return written.mapIndexed { i, file ->
            val name = if (written.size == 1) base else "${base}_page-${(i + 1).toString().padStart(digits, '0')}"
            ImportedFile(file, "$name.png", (source.sizeBytes / written.size).coerceAtLeast(1))
        }
    }

    private fun save(bitmap: Bitmap, target: File) {
        try {
            target.outputStream().buffered().use { bitmap.compress(Bitmap.CompressFormat.PNG, 0, it) }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * pdfium has a fax decoder: the strip is wrapped as a one-page PDF and drawn at its own size, a band at a
     * time. A 600 dpi page is often one strip, and drawn whole it would take 140 MB beside the page itself.
     */
    private suspend fun fax(strip: FaxStrip, scratch: File, rows: (Bitmap, Int) -> Unit) {
        val pdf = File.createTempFile("fax", ".pdf", scratch)
        val band = createBitmap(strip.width, min(FaxStrip.BAND_ROWS, strip.height))
        try {
            pdf.writeBytes(strip.asPdf())
            val drawn = PdfPageReader(context).withPages(pdf) { pages ->
                (0 until strip.height step FaxStrip.BAND_ROWS).all { top ->
                    coroutineContext.ensureActive()
                    pages.renderBand(0, band, top, strip.height).also { if (it) rows(band, top) }
                }
            }
            if (drawn != true) throw TiffException("fax strip not drawn")
        } finally {
            band.recycle()
            pdf.delete()
        }
    }

    private companion object {
        const val MAGIC_BYTES = 4
        val LITTLE = byteArrayOf(0x49, 0x49, 42, 0)
        val BIG = byteArrayOf(0x4D, 0x4D, 0, 42)
    }
}

internal class TiffException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** One fax-coded strip or tile. [k] is PDF's: below 0 for Group 4, 0 for one-dimensional, above 0 for mixed Group 3. */
internal class FaxStrip(
    val data: ByteArray,
    val width: Int,
    val height: Int,
    private val k: Int,
    private val byteAligned: Boolean,
    private val blackIs1: Boolean
) {
    fun asPdf(): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size + PDF_OVERHEAD)
        val offsets = ArrayList<Int>()
        fun text(value: String) = out.write(value.toByteArray(Charsets.ISO_8859_1))
        fun item(body: () -> Unit) {
            offsets += out.size()
            text("${offsets.size} 0 obj\n")
            body()
            text("\nendobj\n")
        }
        val draw = "$width 0 0 $height 0 0 cm /I Do"
        text("%PDF-1.4\n")
        item { text("<</Type/Catalog/Pages 2 0 R>>") }
        item { text("<</Type/Pages/Kids[3 0 R]/Count 1>>") }
        item {
            text(
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 $width $height]/Contents 5 0 R" +
                    "/Resources<</XObject<</I 4 0 R>>>>>>"
            )
        }
        item {
            text(
                "<</Type/XObject/Subtype/Image/Width $width/Height $height/BitsPerComponent 1/ColorSpace/DeviceGray" +
                    "/Filter/CCITTFaxDecode/DecodeParms<</K $k/Columns $width/Rows $height/BlackIs1 $blackIs1" +
                    "/EncodedByteAlign $byteAligned/EndOfBlock false>>/Length ${data.size}>>stream\n"
            )
            out.write(data)
            text("\nendstream")
        }
        item { text("<</Length ${draw.length}>>stream\n$draw\nendstream") }
        val xref = out.size()
        text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { text(it.toString().padStart(OFFSET_DIGITS, '0') + " 00000 n \n") }
        text("trailer<</Size ${offsets.size + 1}/Root 1 0 R>>\nstartxref\n$xref\n%%EOF")
        return out.toByteArray()
    }

    companion object {
        /** How many rows of a strip are drawn at once. */
        const val BAND_ROWS = 1024
        private const val PDF_OVERHEAD = 1024
        private const val OFFSET_DIGITS = 10
    }
}

/** JPEG data inside a TIFF: the tables it shares with its neighbours put back, then Android's decoder. */
internal fun jpegStrip(data: ByteArray, tables: ByteArray?, isRgb: Boolean): Bitmap {
    val out = java.io.ByteArrayOutputStream(data.size + (tables?.size ?: 0) + ADOBE_RGB.size)
    if (data.size < JPEG_MARK) throw TiffException("empty jpeg strip")
    out.write(data, 0, JPEG_MARK)
    // Without this mark a decoder takes three components for YCbCr.
    if (isRgb) out.write(ADOBE_RGB)
    if (tables != null && tables.size > 2 * JPEG_MARK) out.write(tables, JPEG_MARK, tables.size - 2 * JPEG_MARK)
    out.write(data, JPEG_MARK, data.size - JPEG_MARK)
    val bytes = out.toByteArray()
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw TiffException("jpeg strip not decoded")
}

private const val JPEG_MARK = 2
private val ADOBE_RGB = byteArrayOf(-1, 0xEE.toByte(), 0, 14) + "Adobe".toByteArray() +
    byteArrayOf(0, 100, 0, 0, 0, 0, 0)
