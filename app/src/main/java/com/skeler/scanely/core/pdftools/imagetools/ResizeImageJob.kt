/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.imagetools

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.skeler.scanely.core.pdftools.ToolJobInput
import com.skeler.scanely.core.pdftools.ToolResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val SUFFIX_RESIZED = "_resized"
private const val QUALITY = 90
private const val PERCENT = 100.0

/** How the user asked for the new size. */
sealed interface ResizeMode {
    data class Percent(val percent: Int) : ResizeMode

    /**
     * Either bound may be null ("any height"). With [keepAspect] the image fits inside the box;
     * without it, each given bound is applied exactly and a missing one keeps the original side.
     */
    data class Fit(val maxWidth: Int?, val maxHeight: Int?, val keepAspect: Boolean, val noEnlarge: Boolean) :
        ResizeMode
}

/**
 * Scales each image, keeping its format where Android can write it (BMP becomes PNG, HEIC becomes
 * JPEG, a GIF keeps only its first frame). Decoding is sampled down to just above the target
 * first, so shrinking a 50 MP photo never holds 50 MP, and the last step is a filtered scale for a
 * clean result.
 */
@Singleton
class ResizeImageJob @Inject constructor(private val batch: ImageBatch) {

    suspend fun resize(input: ToolJobInput, mode: ResizeMode): ToolResult =
        batch.run(input, label = "resize image", showSizeChange = true) { file ->
            val format = outputFormat(sniff(file))
            val pixels = maxPixels
            // Only JPEG's decoder averages as it samples; the others keep one pixel of each block, which
            // breaks up thin strokes. Those are decoded whole and shrunk here.
            val averages = sniff(file) == ImageFormat.JPEG
            val decoded = decode(file) { full ->
                val size = targetSize(full, mode, pixels)
                if (averages) ImageCodec.sampleToFit(full, size.width, size.height) else 1
            }
            var bitmap = shrink(decoded.bitmap, targetSize(decoded.fullSize, mode, pixels))
            if (format == EncodeFormat.JPEG) bitmap = flattenOnWhite(bitmap)
            ImageOutcome(write(bitmap, file, input.run, SUFFIX_RESIZED, format, QUALITY))
        }

    /** [source] at [size], halved until a filtered scale reads every pixel; recycles [source] when it makes a new one. */
    private fun shrink(source: Bitmap, size: ImageSize): Bitmap {
        var bitmap = source
        while (bitmap.width != size.width || bitmap.height != size.height) {
            val scaled = bitmap.scale(
                if (bitmap.width >= size.width * 2) (bitmap.width + 1) / 2 else size.width,
                if (bitmap.height >= size.height * 2) (bitmap.height + 1) / 2 else size.height,
                filter = true
            )
            bitmap.recycle()
            bitmap = scaled
        }
        return bitmap
    }

    /** The format a resized image is written in: its own where Android can write it. */
    private fun outputFormat(source: ImageFormat): EncodeFormat = when (source) {
        ImageFormat.PNG, ImageFormat.BMP -> EncodeFormat.PNG
        ImageFormat.WEBP -> EncodeFormat.WEBP_LOSSY
        ImageFormat.GIF -> EncodeFormat.GIF
        ImageFormat.JPEG, ImageFormat.HEIF, ImageFormat.OTHER -> EncodeFormat.JPEG
    }

    companion object {
        /** The new upright size for an image of upright size [full]; never below 1 px a side. */
        fun targetSize(full: ImageSize, mode: ResizeMode, maxPixels: Long): ImageSize {
            val (width, height) = when (mode) {
                is ResizeMode.Percent -> {
                    val scale = mode.percent / PERCENT
                    full.width * scale to full.height * scale
                }
                is ResizeMode.Fit -> fit(full, mode)
            }
            var w = max(1, width.roundToInt())
            var h = max(1, height.roundToInt())
            // Enlarging is capped by the same pixel budget decoding is, scaled down evenly.
            val pixels = w.toLong() * h
            if (pixels > maxPixels) {
                val shrink = sqrt(maxPixels.toDouble() / pixels)
                w = max(1, (w * shrink).toInt())
                h = max(1, (h * shrink).toInt())
            }
            return ImageSize(w, h)
        }

        private fun fit(full: ImageSize, mode: ResizeMode.Fit): Pair<Double, Double> {
            val w = full.width.toDouble()
            val h = full.height.toDouble()
            return if (mode.keepAspect) fitKeepingAspect(w, h, mode) else fitStretching(w, h, mode)
        }

        private fun fitKeepingAspect(w: Double, h: Double, mode: ResizeMode.Fit): Pair<Double, Double> {
            var scale = min(
                mode.maxWidth?.let { it / w } ?: Double.MAX_VALUE,
                mode.maxHeight?.let { it / h } ?: Double.MAX_VALUE
            )
            if (scale == Double.MAX_VALUE) scale = 1.0
            if (mode.noEnlarge) scale = min(scale, 1.0)
            return w * scale to h * scale
        }

        private fun fitStretching(w: Double, h: Double, mode: ResizeMode.Fit): Pair<Double, Double> {
            var tw = mode.maxWidth?.toDouble() ?: w
            var th = mode.maxHeight?.toDouble() ?: h
            if (mode.noEnlarge) {
                tw = min(tw, w)
                th = min(th, h)
            }
            return tw to th
        }
    }
}
