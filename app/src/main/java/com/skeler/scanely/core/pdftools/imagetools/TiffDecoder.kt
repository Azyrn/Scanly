/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.imagetools

import android.graphics.Bitmap
import com.skeler.scanely.core.image.orientationMatrix
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.min

/** One page's tags. The file is untrusted: every count and offset is checked before it is used. */
internal class TiffDirectory private constructor(private val order: ByteOrder, private val tags: Map<Int, Tag>) {

    private class Tag(val type: Int, val bytes: ByteArray)

    val littleEndian: Boolean get() = order == ByteOrder.LITTLE_ENDIAN

    fun int(tag: Int, default: Int): Int = ints(tag)?.firstOrNull() ?: default

    fun bytes(tag: Int): ByteArray? = tags[tag]?.bytes

    fun ints(tag: Int): IntArray? {
        val value = tags[tag] ?: return null
        val buffer = ByteBuffer.wrap(value.bytes).order(order)
        return when (value.type) {
            BYTE, UNDEFINED -> IntArray(value.bytes.size) { value.bytes[it].toUByte().toInt() }
            SHORT -> buffer.asShortBuffer().let { all -> IntArray(all.remaining()) { all[it].toUShort().toInt() } }
            LONG -> IntArray(value.bytes.size / Int.SIZE_BYTES) { buffer.getInt(it * Int.SIZE_BYTES) }
            else -> null
        }
    }

    companion object {
        private const val BYTE = 1
        private const val SHORT = 3
        private const val LONG = 4
        private const val UNDEFINED = 7
        private val SIZES = mapOf(BYTE to 1, SHORT to 2, LONG to 4, UNDEFINED to 1)
        private const val ENTRY = 12
        private const val INLINE = 4
        private const val HEADER = 8
        private const val MAX_PAGES = 2000
        private const val MAX_TAG_BYTES = 16 shl 20
        private const val REDUCED = 1

        /** Every page in the file; the small previews some programs add beside them are left out. */
        fun readAll(input: RandomAccessFile): List<TiffDirectory> {
            val head = read(input, 0, HEADER)
            val order = if (head[0] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            var offset = ByteBuffer.wrap(head).order(order).getInt(INLINE).toUInt().toLong()
            val seen = HashSet<Long>()
            val pages = ArrayList<TiffDirectory>()
            while (offset != 0L && seen.add(offset) && seen.size <= MAX_PAGES) {
                val count = ByteBuffer.wrap(read(input, offset, 2)).order(order).short.toUShort().toInt()
                val entries = ByteBuffer.wrap(read(input, offset + 2, count * ENTRY + INLINE)).order(order)
                val page = TiffDirectory(order, tags(input, entries, count))
                if (page.int(TiffTag.SUBFILE, 0) and REDUCED == 0) pages += page
                offset = entries.getInt(count * ENTRY).toUInt().toLong()
            }
            if (pages.isEmpty()) throw TiffException("no pages")
            return pages
        }

        private fun tags(input: RandomAccessFile, entries: ByteBuffer, count: Int): Map<Int, Tag> {
            val tags = HashMap<Int, Tag>()
            for (i in 0 until count) {
                val at = i * ENTRY
                val type = entries.getShort(at + 2).toInt()
                val size = (SIZES[type] ?: continue) * entries.getInt(at + 4).toUInt().toLong()
                if (size > MAX_TAG_BYTES) throw TiffException("tag of $size bytes")
                val value = if (size <= INLINE) {
                    ByteArray(size.toInt()) { entries.get(at + HEADER + it) }
                } else {
                    read(input, entries.getInt(at + HEADER).toUInt().toLong(), size.toInt())
                }
                tags[entries.getShort(at).toUShort().toInt()] = Tag(type, value)
            }
            return tags
        }

        fun read(input: RandomAccessFile, offset: Long, size: Int): ByteArray {
            if (offset < 0 || size < 0 || offset + size > input.length()) throw TiffException("points past the end")
            return ByteArray(size).also {
                input.seek(offset)
                input.readFully(it)
            }
        }
    }
}

internal object TiffTag {
    const val SUBFILE = 254
    const val WIDTH = 256
    const val HEIGHT = 257
    const val BITS = 258
    const val COMPRESSION = 259
    const val PHOTOMETRIC = 262
    const val FILL_ORDER = 266
    const val STRIP_OFFSETS = 273
    const val ORIENTATION = 274
    const val SAMPLES = 277
    const val ROWS_PER_STRIP = 278
    const val STRIP_BYTES = 279
    const val PLANAR = 284
    const val FAX3_OPTIONS = 292
    const val PREDICTOR = 317
    const val COLOR_MAP = 320
    const val TILE_WIDTH = 322
    const val TILE_HEIGHT = 323
    const val TILE_OFFSETS = 324
    const val TILE_BYTES = 325
    const val EXTRA_SAMPLES = 338
    const val SAMPLE_FORMAT = 339
    const val JPEG_TABLES = 347
}

/**
 * Draws one page into a bitmap, strip by strip (or tile by tile). [fax] decodes a fax-coded piece and hands it
 * back in bands, each with the row it starts at: one such strip is often the whole page, in thirty times less data.
 */
internal class TiffDecoder(
    private val input: RandomAccessFile,
    private val page: TiffDirectory,
    maxPixels: Long,
    private val fax: suspend (FaxStrip, (Bitmap, Int) -> Unit) -> Unit
) {
    private val width = page.int(TiffTag.WIDTH, 0)
    private val height = page.int(TiffTag.HEIGHT, 0)
    private val compression = page.int(TiffTag.COMPRESSION, NONE)
    private val photometric = page.int(TiffTag.PHOTOMETRIC, WHITE_IS_ZERO)
    private val samples = page.int(TiffTag.SAMPLES, 1)
    private val bits = page.int(TiffTag.BITS, 1)
    private val predictor = page.int(TiffTag.PREDICTOR, 1)
    private val tiled = page.ints(TiffTag.TILE_OFFSETS) != null
    private val pieceWidth = if (tiled) page.int(TiffTag.TILE_WIDTH, 0) else width
    private val pieceHeight = if (tiled) {
        page.int(TiffTag.TILE_HEIGHT, 0)
    } else {
        // "All rows in one strip" is often written as the largest number there is, which reads as below zero.
        page.int(TiffTag.ROWS_PER_STRIP, height).let { if (it <= 0) height else min(it, height) }
    }
    private val palette = page.ints(TiffTag.COLOR_MAP)
    private val hasAlpha = photometric == RGB && samples > RGB_SAMPLES &&
        page.int(TiffTag.EXTRA_SAMPLES, 0).let { it == 1 || it == 2 }

    /** How many times smaller, each way, the page is drawn so that it fits in memory; 1 is its own size. */
    val shrink: Int = generateSequence(1) { it * 2 }
        .first { width.toLong() * height / it / it <= maxPixels || it > MAX_SHRINK }

    init {
        val sides = listOf(width, height, pieceWidth, pieceHeight)
        // A piece is unpacked whole, except a fax strip.
        val bands = compression in FAXES && !tiled
        val held = pieceWidth.toLong() * if (bands) min(pieceHeight, FaxStrip.BAND_ROWS) else pieceHeight
        if (sides.any { it <= 0 } || shrink > MAX_SHRINK || held > maxPixels) {
            throw TiffException("unusable size ${width}x$height")
        }
        if (tiled && (pieceWidth % shrink != 0 || pieceHeight % shrink != 0)) throw TiffException("odd tiles")
        val planar = samples > 1 && page.int(TiffTag.PLANAR, 1) != 1
        val enough = samples >= when (photometric) {
            RGB, YCBCR -> RGB_SAMPLES
            CMYK -> CMYK_SAMPLES
            else -> 1
        }
        val integers = page.int(TiffTag.SAMPLE_FORMAT, 1) == 1
        val layout = !planar && enough && samples <= MAX_SAMPLES
        if (!layout || !integers || bits !in BIT_DEPTHS) {
            throw TiffException("unsupported samples")
        }
        if (photometric !in COLOURS) {
            throw TiffException("unsupported colours $photometric")
        }
        if (photometric == YCBCR && compression != JPEG) throw TiffException("unsupported YCbCr")
        if (photometric == PALETTE && (bits > BYTE_BITS || (palette?.size ?: 0) < RGB_SAMPLES shl bits)) {
            throw TiffException("no palette")
        }
    }

    suspend fun decode(): Bitmap {
        val offsets = page.ints(if (tiled) TiffTag.TILE_OFFSETS else TiffTag.STRIP_OFFSETS)
        val sizes = page.ints(if (tiled) TiffTag.TILE_BYTES else TiffTag.STRIP_BYTES)
        val across = (width + pieceWidth - 1) / pieceWidth
        val down = (height + pieceHeight - 1) / pieceHeight
        if (offsets == null || sizes == null || min(offsets.size, sizes.size).toLong() < across.toLong() * down) {
            throw TiffException("missing pieces")
        }
        val canvas = TiffCanvas(width, height, shrink)
        val bitmap = canvas.bitmap
        var done = false
        try {
            for (i in 0 until across * down) {
                val data = TiffDirectory.read(input, offsets[i].toUInt().toLong(), sizes[i])
                piece(canvas, data, i % across * pieceWidth, i / across * pieceHeight)
            }
            bitmap.setHasAlpha(hasAlpha)
            done = true
        } finally {
            if (!done) bitmap.recycle()
        }
        return upright(bitmap)
    }

    private suspend fun piece(canvas: TiffCanvas, data: ByteArray, left: Int, top: Int) {
        val columns = min(pieceWidth, width - left)
        val rows = min(pieceHeight, height - top)
        // The last strip holds only the rows that are left; a tile is always whole.
        val coded = if (tiled) pieceHeight else rows
        when (compression) {
            JPEG -> {
                val strip = jpegStrip(data, page.bytes(TiffTag.JPEG_TABLES), photometric == RGB)
                try {
                    copy(strip, canvas, left, top, columns, rows)
                } finally {
                    strip.recycle()
                }
            }
            in FAXES -> fax(faxStrip(data, coded)) { band, first ->
                copy(band, canvas, left, top + first, columns, min(band.height, rows - first))
            }
            else -> {
                val stride = (pieceWidth.toLong() * samples * bits + BYTE_BITS - 1) / BYTE_BITS
                val raw = unpack(data, Math.toIntExact(stride * coded))
                if (predictor == DIFFERENCES) undoDifferences(raw, stride.toInt(), coded)
                val line = IntArray(columns)
                for (y in 0 until rows) {
                    colours(raw, y * stride.toInt(), line)
                    canvas.row(line, left, top + y)
                }
            }
        }
    }

    private fun copy(from: Bitmap, to: TiffCanvas, left: Int, top: Int, columns: Int, rows: Int) {
        if (from.width < columns || from.height < rows) throw TiffException("short piece")
        val line = IntArray(columns)
        for (y in 0 until rows) {
            from.getPixels(line, 0, columns, 0, y, columns, 1)
            to.row(line, left, top + y)
        }
    }

    private fun faxStrip(data: ByteArray, rows: Int): FaxStrip {
        if (samples != 1 || bits != 1) throw TiffException("fax data with $samples samples")
        if (page.int(TiffTag.FILL_ORDER, 1) == 2) {
            for (i in data.indices) data[i] = (Integer.reverse(data[i].toInt()) ushr REVERSE_SHIFT).toByte()
        }
        val mixed = page.int(TiffTag.FAX3_OPTIONS, 0) and 1 != 0
        val k = when {
            compression == FAX4 -> -1
            compression == FAX3 && mixed -> 1
            else -> 0
        }
        // A fax's black runs are ones, and TIFF says which of the two values is black on paper.
        return FaxStrip(data, pieceWidth, rows, k, compression == CCITT_RLE, blackIs1 = photometric == BLACK_IS_ZERO)
    }

    private fun unpack(data: ByteArray, size: Int): ByteArray = when (compression) {
        NONE -> if (data.size >= size) data else data.copyOf(size)
        PACK_BITS -> packBits(data, size)
        LZW -> TiffLzw.decode(data, size)
        DEFLATE, OLD_DEFLATE -> inflate(data, size)
        else -> throw TiffException("unsupported compression $compression")
    }

    private fun packBits(data: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        var read = 0
        var written = 0
        while (read < data.size && written < size) {
            val n = data[read++].toInt()
            if (n >= 0) {
                val count = minOf(n + 1, data.size - read, size - written)
                data.copyInto(out, written, read, read + count)
                read += n + 1
                written += count
            } else if (n != Byte.MIN_VALUE.toInt() && read < data.size) {
                val count = min(1 - n, size - written)
                out.fill(data[read++], written, written + count)
                written += count
            }
        }
        return out
    }

    private fun inflate(data: ByteArray, size: Int): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArray(size)
            var written = 0
            while (written < size) {
                val n = inflater.inflate(out, written, size - written)
                if (n == 0) break
                written += n
            }
            return out
        } catch (e: DataFormatException) {
            throw TiffException("damaged deflate data", e)
        } finally {
            inflater.end()
        }
    }

    /** Each sample was stored as its difference from the pixel to its left. */
    private fun undoDifferences(raw: ByteArray, stride: Int, rows: Int) {
        for (y in 0 until rows) {
            val start = y * stride
            when (bits) {
                BYTE_BITS -> for (i in start + samples until start + stride) {
                    raw[i] = (raw[i] + raw[i - samples]).toByte()
                }
                WORD_BITS -> for (i in start + samples * 2 until start + stride - 1 step 2) {
                    val sum = word(raw, i) + word(raw, i - samples * 2)
                    raw[i + if (page.littleEndian) 1 else 0] = (sum shr BYTE_BITS).toByte()
                    raw[i + if (page.littleEndian) 0 else 1] = sum.toByte()
                }
                else -> throw TiffException("differences of $bits bits")
            }
        }
    }

    private fun word(raw: ByteArray, at: Int): Int {
        val first = raw[at].toUByte().toInt()
        val second = raw[at + 1].toUByte().toInt()
        return if (page.littleEndian) second shl BYTE_BITS or first else first shl BYTE_BITS or second
    }

    /** Sample [n] of the row at [start], as stored. */
    private fun sample(raw: ByteArray, start: Int, n: Int): Int = when (bits) {
        BYTE_BITS -> raw[start + n].toUByte().toInt()
        WORD_BITS -> word(raw, start + n * 2)
        else -> {
            val bit = n * bits
            val byte = raw[start + bit / BYTE_BITS].toUByte().toInt()
            byte shr (BYTE_BITS - bits - bit % BYTE_BITS) and ((1 shl bits) - 1)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun colours(raw: ByteArray, start: Int, line: IntArray) {
        val top = (1 shl bits) - 1
        fun level(x: Int, n: Int) = sample(raw, start, x * samples + n) * FULL / top
        for (x in line.indices) {
            line[x] = when (photometric) {
                WHITE_IS_ZERO -> argb(FULL, FULL - level(x, 0))
                BLACK_IS_ZERO -> argb(FULL, level(x, 0))
                PALETTE -> sample(raw, start, x * samples).let { i ->
                    val map = palette!!
                    fun entry(n: Int) = map[i + (n shl bits)] shr BYTE_BITS
                    argb(FULL, entry(0), entry(1), entry(2))
                }
                RGB -> argb(if (hasAlpha) level(x, RGB_SAMPLES) else FULL, level(x, 0), level(x, 1), level(x, 2))
                else -> {
                    val light = FULL - level(x, CMYK_SAMPLES - 1)
                    fun ink(n: Int) = (FULL - level(x, n)) * light / FULL
                    argb(FULL, ink(0), ink(1), ink(2))
                }
            }
        }
    }

    private fun argb(alpha: Int, red: Int, green: Int = red, blue: Int = red): Int =
        alpha shl ALPHA_SHIFT or (red shl RED_SHIFT) or (green shl BYTE_BITS) or blue

    private fun upright(bitmap: Bitmap): Bitmap {
        val matrix = orientationMatrix(page.int(TiffTag.ORIENTATION, 1)) ?: return bitmap
        val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
        if (turned !== bitmap) bitmap.recycle()
        return turned
    }

    private companion object {
        const val NONE = 1
        const val CCITT_RLE = 2
        const val FAX3 = 3
        const val FAX4 = 4
        const val LZW = 5
        const val JPEG = 7
        const val DEFLATE = 8
        const val PACK_BITS = 32773
        const val OLD_DEFLATE = 32946
        val FAXES = setOf(CCITT_RLE, FAX3, FAX4)

        /** Four times each way brings a 1200 dpi A4 page, or a 600 dpi A2 one, down to what any phone can hold. */
        const val MAX_SHRINK = 4

        const val WHITE_IS_ZERO = 0
        const val BLACK_IS_ZERO = 1
        const val RGB = 2
        const val PALETTE = 3
        const val CMYK = 5
        const val YCBCR = 6
        val COLOURS = setOf(WHITE_IS_ZERO, BLACK_IS_ZERO, RGB, PALETTE, CMYK, YCBCR)

        const val DIFFERENCES = 2
        const val RGB_SAMPLES = 3
        const val CMYK_SAMPLES = 4
        const val MAX_SAMPLES = 8
        const val BYTE_BITS = 8
        const val WORD_BITS = 16
        const val FULL = 255
        const val ALPHA_SHIFT = 24
        const val RED_SHIFT = 16
        const val REVERSE_SHIFT = 24
        val BIT_DEPTHS = setOf(1, 2, 4, BYTE_BITS, WORD_BITS)
    }
}

/** TIFF's LZW: codes of 9 to 12 bits, high bit first, growing one code early. */
internal object TiffLzw {
    private const val CLEAR = 256
    private const val END = 257
    private const val FIRST = 258
    private const val MIN_BITS = 9
    private const val MAX_BITS = 12
    private const val CODES = 1 shl MAX_BITS
    private const val BYTE_BITS = 8
    private const val READ_BYTES = 3

    // One loop over shared state: splitting it would pass every variable around.
    @Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements")
    fun decode(data: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        // A code's text is where it was last written: the previous code's, plus one byte.
        val start = IntArray(CODES)
        val length = IntArray(CODES)
        var next = FIRST
        var bits = MIN_BITS
        var written = 0
        var previousAt = 0
        var previousLength = 0
        var bit = 0L
        while (written < size && bit + bits <= data.size * BYTE_BITS.toLong()) {
            val code = code(data, bit, bits)
            bit += bits
            if (code == END) break
            if (code == CLEAR) {
                next = FIRST
                bits = MIN_BITS
                previousLength = 0
                continue
            }
            val at = written
            if (code < CLEAR) {
                out[written++] = code.toByte()
            } else {
                val fresh = code == next && previousLength > 0
                if (!fresh && code >= next) throw TiffException("damaged LZW data")
                val from = if (fresh) previousAt else start[code]
                val count = if (fresh) previousLength + 1 else length[code]
                // Byte by byte: a fresh code's text overlaps its own copy.
                var i = 0
                while (i < count && written < size) out[written++] = out[from + i++]
            }
            if (previousLength > 0 && next < CODES) {
                start[next] = previousAt
                length[next] = previousLength + 1
                next++
            }
            previousAt = at
            previousLength = written - at
            if (next >= (1 shl bits) - 1 && bits < MAX_BITS) bits++
        }
        return out
    }

    private fun code(data: ByteArray, bit: Long, bits: Int): Int {
        val at = (bit / BYTE_BITS).toInt()
        var value = 0
        for (i in 0 until READ_BYTES) value = value shl BYTE_BITS or (data.getOrElse(at + i) { 0 }.toUByte().toInt())
        return value shr (READ_BYTES * BYTE_BITS - bits - (bit % BYTE_BITS).toInt()) and ((1 shl bits) - 1)
    }
}
