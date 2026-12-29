/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Finds where a printed form wants its answer, by looking at the page as an image around the finger.
 * It works the same for a scan and for a PDF that only draws its boxes, since neither says where they are.
 *
 * [luma] gives a pixel's brightness, 0 to 255; [scale] is pixels per point.
 */
class PaperForm private constructor(private val page: PaperPage) {

    constructor(width: Int, height: Int, scale: Float, luma: Luma) : this(PaperPage(width, height, scale, luma))

    constructor(page: Bitmap, pageWidthPt: Float) : this(
        page.width,
        page.height,
        page.width / pageWidthPt,
        greyOf(page).let { grey ->
            val width = page.width
            Luma { x, y -> grey[y * width + x].toInt() and BYTE }
        }
    )

    private val scale = page.scale
    private val places = PlainPlaces(page)

    /** The spot around [point], in page points, or null when nothing there asks to be filled in. */
    fun spotAt(point: Offset): PaperSpot? {
        val x = (point.x * scale).toInt()
        val y = (point.y * scale).toInt()
        if (!page.isInside(x, y)) return null
        page.lookAt(x, y)
        // The nearest line below the finger, ruled or dotted.
        fun rule() = (y..min(page.height - 1, y + px(MAX_DROP_PT))).firstNotNullOfOrNull { page.ruleAt(x, it) }
        return square(x, y) ?: rule()?.let { roomOn(it, x, y) }?.spot
    }

    /**
     * Every spot of the page that plainly asks to be filled in, each found from the ink that starts just below it.
     * Stricter than [spotAt], where a finger has already said that the place is meant.
     */
    fun spots(): List<PaperSpot> {
        val found = mutableListOf<PaperSpot>()
        val lift = px(SEED_LIFT_PT)
        val tile = px(PAPER_REACH_PT)
        for (x in px(SEED_STEP_PT) / 2 until page.width step px(SEED_STEP_PT)) {
            for (y in lift until page.height) {
                if ((y - lift) % tile == 0) page.lookAt(x, y)
                val isNew = isInk(x, y) && !isInk(x, y - 1) &&
                    Offset(x / scale, (y - lift) / scale).let { seed -> found.none { it.contains(seed) } }
                if (isNew) plainSpot(x, y, y - lift)?.let { found += it }
            }
        }
        return found
    }

    /** [fields] with what the page tells about their order. */
    fun sheetOf(fields: List<PaperField>, knownSide: Boolean? = null): PaperSheet {
        val side = PaperSide(page)
        val isRightToLeft = knownSide ?: side.isRightToLeft(fields)
        val bare = fields.filter { !it.isSquare && side.isBare(it, isRightToLeft == true) }.toSet()
        val dividers = PaperDividers(page, fields, bare, isRightToLeft == true).find() +
            PaperHeadings(page, fields, isRightToLeft == true).find()
        val sheet = PaperSheet(fields, dividers, isRightToLeft, bare)
        return sheet.copy(fields = sheet.inReadingOrder(fields))
    }

    /** Whether the paper right above and below [cell] is empty, where the cells of a table have more of the table. */
    fun standsAlone(cell: PaperSpot): Boolean {
        val box = cell.box
        val slope = tan(Math.toRadians(cell.tiltDegrees.toDouble())).toFloat()
        page.lookAt((box.center.x * scale).toInt(), (box.center.y * scale).toInt())
        // With its walls, which go on through the rows of a table.
        return ((box.left * scale).toInt() - px(WALL_PT)..(box.right * scale).toInt() + px(WALL_PT)).none { x ->
            val climb = (x / scale - box.left) * slope
            (px(BESIDE_LINE_PT)..px(ALONE_PT)).any {
                isInk(x, ((box.top + climb) * scale).toInt() - it) ||
                    isInk(x, ((box.bottom + climb) * scale).toInt() + it)
            }
        }
    }

    private fun plainSpot(x: Int, inkRow: Int, y: Int): PaperSpot? {
        val square = square(x, y)
        if (square != null) return square.takeIf { places.isPlainSquare(it.box) }
        // Most ink on a page is print, with the row above it too close to write between.
        if ((px(LINE_LIFT_PT)..px(PLAIN_ROOM_PT)).any { isInk(x, inkRow - it) }) return null
        return page.ruleAt(x, inkRow)?.let { roomOn(it, x, y) }?.takeIf(places::isPlainRoom)?.spot
    }

    /** Four sides of about one length, each mostly unbroken, around an empty middle. */
    private fun square(x: Int, y: Int): PaperSpot? {
        val reach = px(MAX_SQUARE_PT)
        val columns = between(x, reach) { isInk(it, y) } ?: return null
        val rows = between(y, reach) { isInk(x, it) } ?: return null
        val across = columns.last - columns.first
        val down = rows.last - rows.first
        val isSquare = across in px(MIN_SQUARE_PT)..reach && abs(across - down) <= across * UNEVEN
        if (!isSquare) return null
        val slack = px(SIDE_SLACK_PT)
        val hasSides = listOf(rows.first, rows.last).all { row ->
            columns.count { near(slack) { d -> isInk(it, row + d) } } >= across * SIDE_SHARE
        } && listOf(columns.first, columns.last).all { column ->
            rows.count { near(slack) { d -> isInk(column + d, it) } } >= down * SIDE_SHARE
        }
        if (!hasSides) return null
        val box = Rect(
            columns.first / scale,
            rows.first / scale,
            (columns.last + 1) / scale,
            (rows.last + 1) / scale
        )
        return PaperSpot(box, isSquare = true)
    }

    /** The empty room above [rule], the line below the finger, around ([x], [y]). */
    private fun roomOn(rule: Rule, x: Int, y: Int): Room? {
        val here = page.clearanceAt(x, rule)
        if (here < px(MIN_ROOM_PT) || rule.rowAt(x) - y > here) return null
        // Sideways from the finger under any label with room to write below it, until a word on the line
        // itself or a side of the cell. The lowest of those labels then says how high the text may reach.
        val least = min(here, px(UNDER_LABEL_PT))
        fun edge(columns: IntProgression) = columns.takeWhile { page.clearanceAt(it, rule) >= least }.lastOrNull() ?: x
        val left = edge(x downTo rule.first)
        val right = edge(x..rule.last)
        if (right - left < px(MIN_WIDTH_PT)) return null
        // On a crooked scan the sides of the cell lean over its first columns, which takes no room from the text.
        val slant = px(MAX_ROOM_PT * tan(Math.toRadians(abs(rule.tilt).toDouble())).toFloat())
        val room = (left + slant..right - slant).minOfOrNull { page.clearanceAt(it, rule) } ?: here
        val start = rule.rowAt(left)
        val box = Rect(left / scale, (start - room) / scale, right / scale, start / scale)
        val spot = PaperSpot(
            box,
            isSquare = false,
            isCell = page.isSide(left - 1, rule) || page.isSide(right + 1, rule),
            tiltDegrees = rule.tilt,
            printLiftPt = printLiftBefore(left, rule)?.let { it / scale }
        )
        return Room(spot, rule, left, right)
    }

    /** The baseline of the print that ends just before [left], as its height above the line. */
    private fun printLiftBefore(left: Int, rule: Rule): Int? {
        val columns = (left - 1 downTo max(rule.first, left - px(PRINT_REACH_PT)))
            .takeWhile { !page.isSide(it, rule) }
        val lifts = columns.map { page.clearanceAt(it, rule) + 1 }.filter { it <= px(MAX_LIFT_PT) }.sorted()
        // Most letters stand on the baseline; the few lower ones are a comma or the tail of a "y".
        // Narrower than a letter it is only the side of the cell, slanting on a crooked scan.
        return if (lifts.size < px(MIN_LETTER_PT)) null else lifts[lifts.size / LOW_LETTERS]
    }

    private fun isInk(x: Int, y: Int) = page.isInk(x, y)

    private fun px(points: Float) = page.px(points)

    private companion object {
        const val SEED_STEP_PT = 5f
        const val SEED_LIFT_PT = 2.5f
        const val PLAIN_ROOM_PT = 10f
        const val PAPER_REACH_PT = 14f
        const val MIN_SQUARE_PT = 5f
        const val MAX_SQUARE_PT = 24f
        const val UNEVEN = 0.35f
        const val SIDE_SLACK_PT = 0.8f
        const val SIDE_SHARE = 0.85f
        const val MAX_DROP_PT = 34f
        const val PRINT_REACH_PT = 14f
        const val MAX_LIFT_PT = 7f
        const val LOW_LETTERS = 4
        const val MIN_LETTER_PT = 2.5f
        const val LINE_LIFT_PT = 1.5f
        const val UNDER_LABEL_PT = 8f
        const val MIN_WIDTH_PT = 10f
        const val MIN_ROOM_PT = 6f
        const val MAX_ROOM_PT = 40f
        const val WALL_PT = 3f
        const val BESIDE_LINE_PT = 4f
        const val ALONE_PT = 9f
    }
}

/** Room to write from column [left] to [right] of the line [rule]. */
internal class Room(val spot: PaperSpot, val rule: Rule, val left: Int, val right: Int)
