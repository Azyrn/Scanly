/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.stamp

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.skeler.scanely.core.pdfeditor.form.lumaOf
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A picture of a stamp on white paper, and the stamp without that paper.
 *
 * Unlike a signature, which is all ink of one colour, a stamp may have several and solid areas. So nothing is
 * cut along an edge: each pixel keeps just the ink that, laid over the paper, gives back the pixel. Edges stay
 * as soft as they were, and on white the result looks the same as the picture.
 */
class StampPicture(private val picture: Bitmap) {

    private val width = picture.width
    private val height = picture.height
    private val pixels = IntArray(width * height).also { picture.getPixels(it, 0, width, 0, 0, width, height) }
    private val rim = rimOf()

    /** The usual colour along the picture's edge. */
    private val paper = Color.rgb(rim.middle(Color::red), rim.middle(Color::green), rim.middle(Color::blue))

    /** Whether there is white paper to take away: light all around, and not cut out already. */
    val isOnPaper: Boolean = rim.count { isPaper(it) } >= rim.size * RIM_SHARE && lumaOf(paper) >= LIGHT

    /** Null when nothing of the picture is ink. */
    fun withoutPaper(): Bitmap? {
        val red = Shade.over(this) { Color.red(it) }
        val green = Shade.over(this) { Color.green(it) }
        val blue = Shade.over(this) { Color.blue(it) }
        val ink = IntArray(pixels.size) { index ->
            val x = index % width
            val y = index / width
            inkOf(pixels[index], red.at(x, y), green.at(x, y), blue.at(x, y))
        }
        return trimmed(ink)
    }

    /** The picture as it is, without empty margins. */
    fun asIs(): Bitmap = trimmed(pixels) ?: picture

    private fun isPaper(pixel: Int) = Color.alpha(pixel) == OPAQUE &&
        abs(Color.red(pixel) - Color.red(paper)) <= NEAR_PAPER &&
        abs(Color.green(pixel) - Color.green(paper)) <= NEAR_PAPER &&
        abs(Color.blue(pixel) - Color.blue(paper)) <= NEAR_PAPER

    /** The least ink that turns paper of [red], [green] and [blue] into [pixel]. */
    private fun inkOf(pixel: Int, red: Float, green: Float, blue: Float): Int {
        fun missing(paper: Float, part: Int) = (paper - part) / paper
        val cover = maxOf(
            missing(red, Color.red(pixel)),
            missing(green, Color.green(pixel)),
            missing(blue, Color.blue(pixel))
        )
        // The grain of paper and of a JPEG is no ink; it fades out rather than stopping at an edge.
        val share = ((cover - GRAIN) / (CLEAR_INK - GRAIN)).coerceIn(0f, 1f) * min(cover, 1f)
        val alpha = (share * OPAQUE).roundToInt()
        if (alpha == 0) return Color.TRANSPARENT
        fun own(paper: Float, part: Int) = ((part - (1 - cover) * paper) / cover).roundToInt().coerceIn(0, OPAQUE)
        return Color.argb(
            alpha * Color.alpha(pixel) / OPAQUE,
            own(red, Color.red(pixel)),
            own(green, Color.green(pixel)),
            own(blue, Color.blue(pixel))
        )
    }

    private fun trimmed(colours: IntArray): Bitmap? {
        fun isSeen(index: Int) = Color.alpha(colours[index]) >= SEEN
        val rows = (0 until height).filter { y -> (0 until width).any { isSeen(y * width + it) } }
        if (rows.isEmpty()) return null
        val columns = (0 until width).filter { x -> rows.any { isSeen(it * width + x) } }
        val left = max(0, columns.first() - MARGIN)
        val top = max(0, rows.first() - MARGIN)
        val across = min(width, columns.last() + 1 + MARGIN) - left
        val down = min(height, rows.last() + 1 + MARGIN) - top
        val kept = createBitmap(across, down)
        kept.setPixels(colours, top * width + left, width, 0, 0, across, down)
        return kept
    }

    private fun rimOf(): IntArray {
        val deep = max(1, min(width, height) / RIM_PARTS)
        return pixels.filterIndexed { index, _ ->
            val x = index % width
            val y = index / width
            x < deep || y < deep || x >= width - deep || y >= height - deep
        }.toIntArray()
    }

    private fun IntArray.middle(part: (Int) -> Int): Int = map(part).sorted()[size / 2]

    /** One colour of the paper: an even slope, as in a photo it is lighter on the side the light comes from. */
    private class Shade(private val base: Float, private val across: Float, private val down: Float) {
        fun at(x: Int, y: Int): Float = (base + across * x + down * y).coerceIn(1f, OPAQUE.toFloat())

        companion object {
            fun over(stamp: StampPicture, part: (Int) -> Int): Shade {
                // A few tens of thousands of points say as much about the light as all of them.
                val step = max(1, stamp.pixels.size / SAMPLES)
                val seen = stamp.pixels.indices.step(step).filter { stamp.isPaper(stamp.pixels[it]) }
                if (seen.isEmpty()) return Shade(OPAQUE.toFloat(), 0f, 0f)
                val mean = seen.sumOf { part(stamp.pixels[it]) }.toDouble() / seen.size
                fun slope(place: (Int) -> Int): Double {
                    val middle = seen.sumOf { place(it).toLong() }.toDouble() / seen.size
                    val spread = seen.sumOf { (place(it) - middle) * (place(it) - middle) }
                    if (spread == 0.0) return 0.0
                    return seen.sumOf { (place(it) - middle) * (part(stamp.pixels[it]) - mean) } / spread
                }
                val across = slope { it % stamp.width }
                val down = slope { it / stamp.width }
                val middleX = seen.sumOf { (it % stamp.width).toLong() }.toDouble() / seen.size
                val middleY = seen.sumOf { (it / stamp.width).toLong() }.toDouble() / seen.size
                return Shade((mean - across * middleX - down * middleY).toFloat(), across.toFloat(), down.toFloat())
            }
        }
    }

    companion object {
        /** Prints at 600 dpi across the usual size of a stamp, and still opens fast. */
        const val MAX_EDGE = 1400
        private const val OPAQUE = 255
        private const val SAMPLES = 40_000
        private const val RIM_PARTS = 40
        private const val RIM_SHARE = 0.7f
        private const val LIGHT = 150
        private const val NEAR_PAPER = 26
        private const val GRAIN = 0.05f
        private const val CLEAR_INK = 0.16f
        private const val SEEN = 24
        private const val MARGIN = 2
    }
}
