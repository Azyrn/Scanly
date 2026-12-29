/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min

/** Brightness of a pixel, 0 to 255. */
fun interface Luma {
    fun at(x: Int, y: Int): Int
}

/** The ink on a page: which pixels are dark for the paper around them, and the lines they make. */
internal class PaperPage(val width: Int, val height: Int, val scale: Float, private val luma: Luma) {

    private var inkBelow = 0

    /** Takes the paper around ([x], [y]) for what is not ink, from here on. */
    fun lookAt(x: Int, y: Int) {
        inkBelow = paperAround(x, y) - CONTRAST
    }

    fun isInside(x: Int, y: Int) = x in 0 until width && y in 0 until height

    /** The paper's own brightness here; a photographed page is rarely white, nor equally dark everywhere. */
    private fun paperAround(x: Int, y: Int): Int {
        val reach = px(PAPER_REACH_PT)
        val seen = IntArray(BYTE + 1)
        var count = 0
        for (j in max(0, y - reach)..min(height - 1, y + reach) step SAMPLE_STEP) {
            for (i in max(0, x - reach)..min(width - 1, x + reach) step SAMPLE_STEP) {
                seen[luma.at(i, j)]++
                count++
            }
        }
        var left = count * PAPER_SHARE / PERCENT
        return seen.indices.first { value ->
            left -= seen[value]
            left < 0
        }
    }

    fun isInk(x: Int, y: Int) = x in 0 until width && y in 0 until height && luma.at(x, y) < inkBelow

    fun px(points: Float) = max(1, (points * scale).toInt())

    /** How far up from the line at [column] the paper is empty, at most as much as large handwriting needs. */
    fun clearanceAt(column: Int, rule: Rule): Int {
        val row = rule.rowAt(column)
        val highest = min(px(MAX_ROOM_PT), row)
        return (px(LINE_LIFT_PT)..highest).firstOrNull { isInk(column, row - it) }?.minus(1) ?: highest
    }

    /** Whether ink stands on the line at [column] as the side of a cell does, without a break. */
    fun isSide(column: Int, rule: Rule): Boolean {
        val rise = px(LINE_LIFT_PT)..px(SIDE_RISE_PT)
        return rise.count { up -> near(1) { isInk(column + it, rule.rowAt(column) - up) } } >= rise.count() * SIDE_SHARE
    }

    /**
     * [rule] along the top of its ink. Followed, a leaning line is held at one edge going one way and at the
     * other going back, and its own thickness would then pass for print standing on it.
     */
    private fun onTop(rule: Rule): Rule {
        val reach = px(THICKEST_PT)
        var top = rule.rowAt(rule.first)
        val tops = IntArray(rule.last - rule.first + 1) { index ->
            val column = rule.first + index
            val row = rule.rowAt(column)
            val climb = (0..reach).firstOrNull { !isInk(column, row - it) } ?: (reach + 1)
            // A gap says nothing, nor does a side of the cell or a letter that touches the line.
            if (climb in 1..reach) top = row - climb + 1
            top
        }
        return Rule(rule.first, tops, tiltOf(tops))
    }

    /** The line through ([x], [y]), if the ink there is long and unbroken or thin, as print never is. */
    fun ruleAt(x: Int, y: Int): Rule? {
        if (!(-1..1).any { isInk(x, y + it) } && !near(px(DOT_GAP_PT)) { isInk(x + it, y) }) return null
        val before = follow(x, y, -1)
        val rule = Rule(x - before.size, before.reversedArray() + y + follow(x, y, 1))
        val length = rule.last - rule.first
        if (length < px(MIN_LINE_PT)) return null
        val thickest = px(THICKEST_PT)
        val inkUnder = (rule.first..rule.last).count { column ->
            val under = rule.rowAt(column) + thickest
            isInk(column, under) || isInk(column, under + 1)
        }
        // Print breaks up between its letters. What doesn't is a line whatever is under it: the next row's
        // label, a second line, or the shaded row it is the edge of.
        val isSolid = (rule.first..rule.last).count { isInk(it, rule.rowAt(it)) } >= length * SOLID_SHARE
        return if (isSolid || inkUnder < length * PRINT_SHARE) onTop(rule) else null
    }

    /**
     * Whether [rule] is only the tops of a word in [columns], which run together on a blurred scan. The rest of the
     * letters hangs from them.
     */
    fun isTopOfPrint(rule: Rule, columns: IntRange): Boolean {
        val stem = 0..px(THICKEST_PT)
        val stems = columns.filter { x -> stem.all { isInk(x, rule.rowAt(x) + it) } }
        // A heading's bar hangs from a line too, but at one end of it.
        val isSpread = stems.isNotEmpty() && stems.last() - stems.first() >= columns.count() * SPREAD_SHARE
        val letters = 1 + stems.zipWithNext().count { (one, next) -> next > one + 1 }
        return isSpread && letters >= MIN_LETTERS && stems.size >= columns.count() * HANGING_SHARE
    }

    /** The rows of the ink running from ([x], [y]) to one side, across gaps no wider than a dotted line's. */
    private fun follow(x: Int, y: Int, step: Int): IntArray {
        val widestGap = px(DOT_GAP_PT)
        val rows = IntArray(if (step < 0) x else width - 1 - x)
        var length = 0
        var row = y
        var count = 0
        while (count < rows.size && count - length <= widestGap) {
            val at = x + (count + 1) * step
            val lean = LEAN.firstOrNull { isInk(at, row + it) }
            if (lean != null) row += lean
            rows[count++] = row
            if (lean != null) length = count
        }
        return rows.copyOf(length)
    }

    private companion object {
        /** Level first, then a pixel down or up. */
        val LEAN = intArrayOf(0, 1, -1)
        const val PERCENT = 100
        const val SAMPLE_STEP = 3
        const val PAPER_SHARE = 80
        const val PAPER_REACH_PT = 14f
        const val CONTRAST = 45
        const val SIDE_SHARE = 0.85f
        const val MIN_LINE_PT = 24f
        const val DOT_GAP_PT = 4f
        const val THICKEST_PT = 3f
        const val PRINT_SHARE = 0.06f
        const val SOLID_SHARE = 0.9f
        const val MIN_LETTERS = 4
        const val HANGING_SHARE = 0.2f
        const val SPREAD_SHARE = 0.5f
        const val LINE_LIFT_PT = 1.5f
        const val MAX_ROOM_PT = 40f
        const val SIDE_RISE_PT = 8f
    }
}

/** A line from column [first] to [last]; [rows] holds its height at each, since a scan is rarely level. */
internal class Rule(val first: Int, private val rows: IntArray, val tilt: Float = 0f) {
    val last: Int get() = first + rows.size - 1
    fun rowAt(x: Int): Int = rows[(x - first).coerceIn(0, rows.size - 1)]
}

/** From the nearest ink before [at] to the nearest after it, each within [reach]. */
internal inline fun between(at: Int, reach: Int, isInk: (Int) -> Boolean): IntRange? {
    val before = (at downTo at - reach).firstOrNull { isInk(it) } ?: return null
    val after = (at..at + reach).firstOrNull { isInk(it) } ?: return null
    return before..after
}

internal inline fun near(slack: Int, test: (Int) -> Boolean): Boolean = (-slack..slack).any { test(it) }

/** Clockwise degrees a line leans that is at these [rows], one a column; zero for less than its own unevenness. */
private fun tiltOf(rows: IntArray): Float {
    // Fitted over the whole length, because each end alone is a pixel off or more.
    val middle = (rows.size - 1) / 2.0
    val mean = rows.average()
    val slope = rows.withIndex().sumOf { (x, row) -> (x - middle) * (row - mean) } /
        rows.indices.sumOf { (it - middle) * (it - middle) }
    return if (abs(slope * rows.size) <= 1) 0f else Math.toDegrees(atan(slope)).toFloat()
}

/** Every pixel's brightness, read once: looking a whole page over asks for each of them many times. */
internal fun greyOf(page: Bitmap): ByteArray {
    val grey = ByteArray(page.width * page.height)
    val row = IntArray(page.width)
    for (y in 0 until page.height) {
        page.getPixels(row, 0, page.width, 0, y, page.width, 1)
        row.forEachIndexed { x, pixel ->
            val sum = Color.red(pixel) * RED + Color.green(pixel) * GREEN + Color.blue(pixel) * BLUE
            grey[y * page.width + x] = (sum / PARTS).toByte()
        }
    }
    return grey
}

private const val RED = 299
private const val GREEN = 587
private const val BLUE = 114
private const val PARTS = 1000
internal const val BYTE = 0xFF
