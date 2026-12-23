/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.imagetools

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import kotlin.math.min

/**
 * The bitmap a TIFF page is drawn into, row by row. With [shrink] above 1 every square of that many pixels
 * a side becomes their average, so a page too large for the phone's memory is never held whole. Rows come
 * in order; pieces side by side must start on a square's edge.
 */
internal class TiffCanvas(private val width: Int, private val height: Int, private val shrink: Int) {
    val bitmap: Bitmap = createBitmap((width + shrink - 1) / shrink, (height + shrink - 1) / shrink)

    /** Alpha, red, green and blue of each square in the row being filled. */
    private val sums = IntArray(if (shrink == 1) 0 else bitmap.width * CHANNELS)
    private val averages = IntArray(if (shrink == 1) 0 else bitmap.width)

    fun row(line: IntArray, left: Int, y: Int) {
        if (shrink == 1) {
            bitmap.setPixels(line, 0, line.size, left, y, line.size, 1)
            return
        }
        for (x in line.indices) {
            val at = (left + x) / shrink * CHANNELS
            sums[at] += Color.alpha(line[x])
            sums[at + 1] += Color.red(line[x])
            sums[at + 2] += Color.green(line[x])
            sums[at + BLUE] += Color.blue(line[x])
        }
        if (y % shrink == shrink - 1 || y == height - 1) average(left / shrink, (left + line.size - 1) / shrink, y)
    }

    private fun average(first: Int, last: Int, y: Int) {
        for (x in first..last) {
            val pixels = min(shrink, width - x * shrink) * (y % shrink + 1)
            fun mean(channel: Int) = sums[x * CHANNELS + channel] / pixels
            averages[x - first] = Color.argb(mean(0), mean(1), mean(2), mean(BLUE))
        }
        sums.fill(0, first * CHANNELS, (last + 1) * CHANNELS)
        bitmap.setPixels(averages, 0, bitmap.width, first, y / shrink, last - first + 1, 1)
    }

    private companion object {
        const val CHANNELS = 4
        const val BLUE = 3
    }
}
