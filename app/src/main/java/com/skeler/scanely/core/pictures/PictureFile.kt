package com.skeler.scanely.core.pictures

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import com.caverock.androidsvg.SVG
import com.skeler.scanely.core.image.decodeUpright
import com.skeler.scanely.core.text.MdPicture
import com.skeler.scanely.core.text.MdPicture.Format
import com.skeler.scanely.core.text.MdSize
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A picture is kept at up to this many pixels: 32 MB when it is drawn. */
private const val MAX_PIXELS = 8_000_000f
private const val JPEG_QUALITY = 90

/** A drawing is kept this much larger than it is shown, so it is sharp on a phone and on paper. */
private const val DRAWING_SCALE = 3f
private const val MAX_DRAWING_SIDE = 4000f

/** What a browser gives a drawing that names no size. */
private const val DRAWING_WIDTH = 300f
private const val DRAWING_HEIGHT = 150f

/** Bytes in which a drawing has begun. */
private const val DRAWING_HEAD = 4096

private val KEPT = Format.entries.associateBy { it.mimeType }
private val TURNED = ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270

/** What is in [file], made ready for every place a document is drawn; null when it is no picture. */
internal fun readPicture(resolver: ContentResolver, file: File): MdPicture? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return if (bounds.outWidth > 0 && bounds.outHeight > 0) photo(resolver, file, bounds) else drawing(file)
}

private fun photo(resolver: ContentResolver, file: File, bounds: BitmapFactory.Options): MdPicture? {
    val orientation = orientationOf(file)
    val isTurned = orientation in TURNED
    val width = if (isTurned) bounds.outHeight else bounds.outWidth
    val height = if (isTurned) bounds.outWidth else bounds.outHeight
    val scale = minOf(1f, sqrt(MAX_PIXELS / (width.toFloat() * height)))
    val format = KEPT[bounds.outMimeType]
    if (format != null && scale == 1f && orientation <= ExifInterface.ORIENTATION_NORMAL) {
        return MdPicture(file, format, width, height)
    }
    val longest = (max(width, height) * scale).toInt().coerceAtLeast(1)
    val bitmap = resolver.decodeUpright(file.toUri(), longest) ?: return null
    return MdPicture(file, save(bitmap, file), width, height)
}

private fun orientationOf(file: File): Int = try {
    ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
} catch (ignored: java.io.IOException) {
    ExifInterface.ORIENTATION_NORMAL
}

/** Badges and logos are SVG drawings, which nothing that shows a document can read. */
private fun drawing(file: File): MdPicture? {
    val head = file.inputStream().use { input -> ByteArray(DRAWING_HEAD).let { String(it, 0, max(0, input.read(it))) } }
    if ("<svg" !in head) return null
    // An entity can stand for ten others, each of them for ten more, until the phone runs out of memory.
    SVG.setInternalEntitiesEnabled(false)
    val svg = file.inputStream().use(SVG::getFromInputStream)
    val (width, height) = sizeOf(svg)
    val scale = minOf(DRAWING_SCALE, MAX_DRAWING_SIDE / max(width, height), sqrt(MAX_PIXELS / (width * height)))
    if (svg.documentViewBox == null) svg.setDocumentViewBox(0f, 0f, width, height)
    val bitmap = createBitmap(pixels(width * scale), pixels(height * scale))
    svg.setDocumentWidth(bitmap.width.toFloat())
    svg.setDocumentHeight(bitmap.height.toFloat())
    svg.renderToCanvas(Canvas(bitmap))
    return MdPicture(file, save(bitmap, file), pixels(width), pixels(height))
}

/** The size it sets, else that of what is drawn in it. */
private fun sizeOf(svg: SVG): MdSize {
    val box = svg.documentViewBox?.takeIf { it.width() > 0 && it.height() > 0 }
    val width = svg.documentWidth.takeIf { it > 0 } ?: box?.width() ?: DRAWING_WIDTH
    val height = svg.documentHeight.takeIf { it > 0 } ?: box?.let { width * it.height() / it.width() }
    return MdSize(width, height ?: DRAWING_HEIGHT)
}

private fun pixels(length: Float): Int = length.roundToInt().coerceAtLeast(1)

/** Puts [bitmap] in place of what [file] held. */
private fun save(bitmap: Bitmap, file: File): Format {
    val format = if (bitmap.hasAlpha()) Format.PNG else Format.JPEG
    val compress = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    file.outputStream().use { bitmap.compress(compress, JPEG_QUALITY, it) }
    bitmap.recycle()
    return format
}

/** [picture] with about as many pixels as [width] needs, and never more than [maxPixels]. */
internal fun decodePicture(picture: MdPicture, width: Int, maxPixels: Float = MAX_PIXELS): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(picture.file.path, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    var sample = 1
    val pixels = options.outWidth.toFloat() * options.outHeight
    while (options.outWidth / (sample * 2) >= width.coerceAtLeast(1) || pixels / (sample * sample) > maxPixels) {
        sample *= 2
    }
    options.inSampleSize = sample
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(picture.file.path, options)
}
