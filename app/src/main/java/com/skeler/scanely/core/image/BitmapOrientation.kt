package com.skeler.scanely.core.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface

/**
 * A picked picture upright and no longer than [maxEdge] on its longest side, or null when it can't be read.
 * Sampled while decoding: whole, a 50-200 MP camera photo needs 200-800 MB, and the OutOfMemoryError that
 * follows is no Exception, so it crashes the app.
 */
internal fun ContentResolver.decodeUpright(uri: Uri, maxEdge: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(uri, maxEdge) ?: return null }
    val decoded = openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    val fitted = decoded.fitWithin(maxEdge)
    if (fitted !== decoded) decoded.recycle()
    return orientBitmap(uri, fitted)
}

/** Null when the picture can't be measured. */
private fun ContentResolver.sampleSizeFor(uri: Uri, maxEdge: Int): Int? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge * 2) sample *= 2
    return sample
}

/** This bitmap when its longest side is within [maxEdge], else a smaller copy; the caller recycles both. */
internal fun Bitmap.fitWithin(maxEdge: Int): Bitmap {
    val longest = maxOf(width, height)
    if (longest <= maxEdge) return this
    val ratio = maxEdge.toFloat() / longest
    return scale((width * ratio).toInt().coerceAtLeast(1), (height * ratio).toInt().coerceAtLeast(1))
}

/** Camera JPEGs usually store orientation as metadata; re-encoding must bake it into pixels. */
internal fun ContentResolver.orientBitmap(uri: Uri, bitmap: Bitmap): Bitmap {
    val matrix = orientationMatrix(orientationOf(uri)) ?: return bitmap
    val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (upright !== bitmap) bitmap.recycle()
    return upright
}

/** Missing or invalid EXIF metadata leaves the decoded pixels unchanged. */
private fun ContentResolver.orientationOf(uri: Uri): Int? = runCatching {
    openInputStream(uri)?.use {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }
}.getOrNull()

/** The turn or flip that puts a picture with this EXIF (or TIFF) orientation upright; null when it is. */
internal fun orientationMatrix(orientation: Int?): Matrix? {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(HALF_TURN_DEGREES)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(QUARTER_TURN_DEGREES)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(QUARTER_TURN_DEGREES)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-QUARTER_TURN_DEGREES)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-QUARTER_TURN_DEGREES)
        else -> return null
    }
    return matrix
}

private const val QUARTER_TURN_DEGREES = 90f
private const val HALF_TURN_DEGREES = 180f
