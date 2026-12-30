/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.text.hasArabic
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Works out what a line of print on a scan is set in: its [text] is drawn in every bundled face at the size of the
 * picture's ink, and the one that covers that ink best is the face, its size the size.
 */
internal class ScannedLine(line: Bitmap, read: String, private val pageText: PageText) {

    // The number of a line is often bolder than its label, and stands apart from it.
    private val label = LineInk.of(line, isNumbered = true).takeIf { NUMBER.containsMatchIn(read) }
    private val ink = label ?: LineInk.of(line)
    private val text = if (label == null) read else read.replaceFirst(NUMBER, "")

    /** How well each face covers the ink; empty when there is none to cover. */
    private val fits: List<Fit> by lazy {
        ink?.let { ink -> faces().mapNotNull { fit(it, ink) } }.orEmpty().filter { it.score >= LEAST_SCORE }
    }

    /** How well the best of the faces covers this line, up to 1. */
    val score: Float get() = fits.maxOfOrNull { it.score } ?: 0f

    /** What this line says for each family: long lines say it more clearly than short ones. */
    fun votes(): Map<OfficeFamily, Float> = fits.groupBy { it.face.family }
        .mapValues { (_, own) -> own.maxOf { it.score } * min(text.length, FULL_VOTE) }

    /** The style for a picture of [scale] pixels a point, in [usual] where that can be; null when nothing fits. */
    fun style(usual: OfficeFamily, scale: Float): FormTextStyle? {
        val best = fits.maxByOrNull { it.score } ?: return null
        val isUsual = fits.any { it.face.family == usual && it.score >= best.score - TOO_CLOSE }
        val family = if (isUsual) usual else best.face.family
        val (bold, regular) = fits.filter { it.face.family == family }.partition { it.face.isBold }
            .let { (bold, regular) -> bold.firstOrNull() to regular.firstOrNull() }
        // A scanner thickens every letter a little, so bold has to be clearly the better one.
        val isBold = bold != null && bold.score > (regular?.score ?: 0f) + BOLDER
        val fit = (if (isBold) bold else regular) ?: return null
        val size = (fit.sizePx / scale * SIZE_STEPS).roundToInt() / SIZE_STEPS
        return FormTextStyle(fit.face, size, ink!!.colourOf(fit.drawnInk)).takeIf { size in READABLE_PT }
    }

    private fun faces(): List<PrintFace> {
        // Every family draws Arabic from the same face.
        val families = if (hasArabic(text)) listOf(OfficeFamily.TIMES) else OfficeFamily.entries
        return families.flatMap { listOf(PrintFace(it), PrintFace(it, isBold = true)) }
    }

    private class Fit(val face: PrintFace, val sizePx: Float, val score: Float, val drawnInk: Float)

    private fun fit(face: PrintFace, ink: LineInk): Fit? {
        val drawn = pageText.inkOf(face, text)
        if (drawn.width <= 0f || drawn.height <= 0f) return null
        val across = ink.width / drawn.width
        val down = ink.height / drawn.height
        val apart = abs(ln(across / down))
        // The width is the finer measure, unless a missed space or another Arabic hand makes it a different width.
        val size = if (apart <= SAME_SHAPE) across else down
        val picture = createBitmap(ink.columns, ink.rows)
        val paint = pageText.paint(face).apply {
            color = Color.BLACK
            textSize = size
            // Else every letter is moved to a whole pixel, and a long line drifts away from the scanned one.
            isSubpixelText = true
            isLinearText = true
            hinting = Paint.HINTING_OFF
        }
        val styled = pageText.styled(text, face)
        val x = ink.left - drawn.left * size
        val y = ink.top + (ink.height - drawn.height * size) / 2 - drawn.top * size
        val layout = StaticLayout.Builder
            .obtain(styled, 0, styled.length, paint, (drawn.width * size * WIDE).roundToInt() + ink.columns)
            .setTextDirection(TextDirectionHeuristics.LTR).setIncludePad(false).build()
        Canvas(picture).apply {
            translate(x - layout.getLineLeft(0), y - layout.getLineBaseline(0))
            layout.draw(this)
        }
        val alphas = FloatArray(ink.columns * ink.rows).also { alpha ->
            val pixels = IntArray(alpha.size)
            picture.getPixels(pixels, 0, ink.columns, 0, 0, ink.columns, ink.rows)
            pixels.forEachIndexed { i, pixel -> alpha[i] = Color.alpha(pixel) / BYTE.toFloat() }
        }
        picture.recycle()
        return Fit(face, size, ink.likeness(alphas) - apart.toFloat() * SHAPE_COST, alphas.sum())
    }

    private companion object {
        const val LEAST_SCORE = 0.35f
        const val BOLDER = 0.1f
        const val TOO_CLOSE = 0.1f
        const val FULL_VOTE = 20
        const val SIZE_STEPS = 2f
        const val SAME_SHAPE = 0.12f
        const val SHAPE_COST = 0.8f
        const val WIDE = 1.2f
        val READABLE_PT = 4f..72f
        val NUMBER = Regex("^\\d{1,2}[a-z]?[.)]?\\s*(?=\\p{Lu})")
    }
}

/** How dark each pixel of a line's picture is, from 0 for the paper to 1 for full ink, and where that ink is. */
internal class LineInk private constructor(
    val columns: Int,
    val rows: Int,
    private val dark: FloatArray,
    private val across: IntRange,
    private val down: IntRange,
    private val paperArgb: Int,
    private val coreArgb: Int
) {
    val left: Int get() = across.first
    val top: Int get() = down.first
    val width: Int get() = across.last - across.first + 1
    val height: Int get() = down.last - down.first + 1

    /** How well [drawn] covers the same pixels, 1 for exactly. A scan can sit a pixel off, so that is tried too. */
    fun likeness(drawn: FloatArray): Float {
        val other = softened(drawn)
        var place = 0 to 0
        var best = correlation(other, 0, 0)
        repeat(MOST_SHIFTS) {
            val (x, y) = place
            val next = listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)
                .map { it to correlation(other, it.first, it.second) }.maxBy { it.second }
            if (next.second <= best) return best
            place = next.first
            best = next.second
        }
        return best
    }

    /**
     * The colour that makes the same letters, drawn sharply over [drawnInk] pixels, as dark as they look here. In
     * small print no pixel is all ink, so even the darkest are lighter than what it was printed with.
     */
    fun colourOf(drawnInk: Float): Int {
        val deeper = (dark.sum() / (FULL_CORE * drawnInk)).coerceIn(1f, DEEPEST)
        fun part(paper: Int, core: Int) = (paper - (paper - core) * deeper).roundToInt().coerceIn(0, BYTE)
        return Color.rgb(
            part(paperArgb.red, coreArgb.red),
            part(paperArgb.green, coreArgb.green),
            part(paperArgb.blue, coreArgb.blue)
        )
    }

    /** As unsharp as a scanner leaves an edge. */
    private fun softened(sharp: FloatArray) = FloatArray(sharp.size) { index ->
        val x = index % columns
        val y = index / columns
        var sum = 0f
        for (j in max(0, y - 1)..min(rows - 1, y + 1)) for (i in max(0, x - 1)..min(columns - 1, x + 1)) {
            sum += sharp[j * columns + i]
        }
        sum / NEIGHBOURS
    }

    private fun correlation(other: FloatArray, dx: Int, dy: Int): Float {
        var both = 0.0
        var mine = 0.0
        var its = 0.0
        for (y in max(0, -dy) until min(rows, rows - dy)) for (x in max(0, -dx) until min(columns, columns - dx)) {
            val a = dark[y * columns + x]
            val b = other[(y + dy) * columns + x + dx]
            both += a * b
            mine += a * a
            its += b * b
        }
        return if (mine == 0.0 || its == 0.0) 0f else (both / sqrt(mine * its)).toFloat()
    }

    companion object {
        /** Null for a picture without dark print on light paper, or without the number that it [isNumbered] with. */
        fun of(line: Bitmap, isNumbered: Boolean = false): LineInk? {
            val columns = line.width
            val rows = line.height
            val pixels = IntArray(columns * rows)
            line.getPixels(pixels, 0, columns, 0, 0, columns, rows)
            val dark = darknessOf(pixels) ?: return null
            withoutRules(dark, columns, rows)
            val down = ownRows(dark, columns, rows)
            if (down == null || isNumbered && !withoutNumber(dark, columns, rows)) return null
            return extent(columns) { x -> down.maxOf { dark[it * columns + x] } }?.let { across ->
                val paperArgb = colourWhere(pixels, dark) { it <= LEAST_DARK }
                val coreArgb = colourWhere(pixels, dark) { it >= FULL }
                LineInk(columns, rows, dark, across, down, paperArgb, coreArgb)
            }
        }

        private fun darknessOf(pixels: IntArray): FloatArray? {
            val luma = IntArray(pixels.size) { lumaOf(pixels[it]) }
            val sorted = luma.sortedArray()
            val paper = sorted[sorted.size * PAPER_PERCENT / PERCENT]
            val full = sorted[sorted.size * INK_PERCENT / PERCENT]
            // On a dark bar the letters are the light part, and most of the picture is dark.
            val isInked = paper - full >= LEAST_CONTRAST && sorted[sorted.size / 2] > (paper + full) / 2
            if (!isInked) return null
            return FloatArray(luma.size) { ((paper - luma[it]).toFloat() / (paper - full)).coerceIn(0f, 1f) }
        }

        /** The side of a cell or the line under a label is no part of its letters, which are never that long. */
        private fun withoutRules(dark: FloatArray, columns: Int, rows: Int) {
            val longest = (rows * LONGEST_STROKE).toInt()
            for (y in 0 until rows) eraseRuns(dark, y * columns, 1, columns, longest)
            for (x in 0 until columns) eraseRuns(dark, x, columns, rows, rows - 1)
        }

        /** Clears what stands before the first wide gap near the start of the line; false when there is none. */
        private fun withoutNumber(dark: FloatArray, columns: Int, rows: Int): Boolean {
            val isInked = BooleanArray(columns) { x -> (0 until rows).any { dark[it * columns + x] >= FAINT } }
            val start = isInked.indexOf(true)
            val gap = (start + 1 until min(columns, start + (rows * NUMBER_WIDTH).toInt())).firstOrNull { x ->
                (x until min(columns, x + (rows * NUMBER_GAP).toInt())).none { isInked[it] }
            } ?: return false
            for (y in 0 until rows) dark.fill(0f, y * columns, y * columns + gap)
            return true
        }

        /** Clears what is dark for [longest] pixels or more on end, of [count] from [start] on, [step] apart. */
        private fun eraseRuns(dark: FloatArray, start: Int, step: Int, count: Int, longest: Int) {
            var from = 0
            for (i in 0..count) {
                if (i < count && dark[start + i * step] >= FAINT) continue
                if (i - from >= longest) for (k in from until i) dark[start + k * step] = 0f
                from = i + 1
            }
        }

        /** Clears all but the rows of the letters: a strip cut off at the edge of the picture is of another line. */
        private fun ownRows(dark: FloatArray, columns: Int, rows: Int): IntRange? {
            fun isScrap(band: IntRange) =
                (band.first == 0 || band.last == rows - 1) && band.last - band.first < rows * SCRAP_SHARE
            val own = bandsOf((0 until rows).filter { y -> (0 until columns).any { dark[y * columns + it] >= EDGE } })
                .filterNot(::isScrap)
            val kept = if (own.isEmpty()) return null else own.first().first..own.last().last
            for (y in 0 until rows) if (y !in kept) dark.fill(0f, y * columns, (y + 1) * columns)
            return kept
        }

        private fun bandsOf(rows: List<Int>): List<IntRange> = rows.fold(emptyList()) { bands, y ->
            val last = bands.lastOrNull()
            val isNext = last != null && y == last.last + 1
            if (isNext) bands.dropLast(1).plusElement(last.first..y) else bands.plusElement(y..y)
        }

        private fun extent(count: Int, darkest: (Int) -> Float): IntRange? {
            val first = (0 until count).firstOrNull { darkest(it) >= EDGE } ?: return null
            return first..(count - 1 downTo first).first { darkest(it) >= EDGE }
        }

        /** The middle colour of the pixels that are as [dark] as asked for: all ink or all paper, and not an edge. */
        private fun colourWhere(pixels: IntArray, dark: FloatArray, isAsked: (Float) -> Boolean): Int {
            val full = pixels.indices.filter { isAsked(dark[it]) }.map { pixels[it] }
            fun middle(part: (Int) -> Int) = full.map(part).sorted()[full.size / 2]
            val red = middle { it.red }
            val green = middle { it.green }
            val blue = middle { it.blue }
            // A scanner's faint tint is no colour of the print.
            if (maxOf(red, green, blue) - minOf(red, green, blue) >= LEAST_TINT) return Color.rgb(red, green, blue)
            return lumaOf(Color.rgb(red, green, blue)).let { Color.rgb(it, it, it) }
        }

        private const val PERCENT = 100
        private const val PAPER_PERCENT = 85
        private const val INK_PERCENT = 2
        private const val LEAST_CONTRAST = 50
        private const val EDGE = 0.5f
        private const val FULL = 0.85f
        private const val LEAST_DARK = 0.1f

        /** How dark the pixels of the core colour are in the middle. */
        private const val FULL_CORE = 0.92f
        private const val DEEPEST = 1.6f
        private const val FAINT = 0.3f
        private const val LONGEST_STROKE = 1.2f
        private const val SCRAP_SHARE = 0.25f
        private const val LEAST_TINT = 32
        private const val MOST_SHIFTS = 4
        private const val NUMBER_GAP = 0.25f
        private const val NUMBER_WIDTH = 1.5f
        private const val NEIGHBOURS = 9
    }
}
