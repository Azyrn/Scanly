/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Tells the places that plainly ask to be filled in from the other empty ones on a page. */
internal class PlainPlaces(private val page: PaperPage) {

    fun isPlainSquare(box: Rect) = box.width >= PLAIN_SQUARE_PT && isBlank(box) && isClosed(box)

    fun isPlainRoom(room: Room): Boolean {
        val box = room.spot.box
        // Not a sliver left under a paragraph, nor a margin beside one.
        val isRoomy = box.height >= PLAIN_ROOM_PT && (room.spot.isCell || box.width >= PLAIN_LINE_PT)
        val isLine = isRoomy && isUnbroken(room.rule, room.left..room.right) && !isAboveFrame(room)
        val isBesidePrint = isAfterHeading(room, -1) || isAfterHeading(room, 1) || isUnderParagraph(room)
        return isLine && !isBesidePrint && !page.isTopOfPrint(room.rule, room.left..room.right)
    }

    private fun isBlank(square: Rect): Boolean {
        val inner = square.deflate(SQUARE_EDGE_PT)
        val columns = px(inner.left)..px(inner.right)
        val rows = px(inner.top)..px(inner.bottom)
        return rows.sumOf { row -> columns.count { isInk(it, row) } } <= columns.count() * rows.count() * SPECKS
    }

    /** Whether the square has corners and four straight sides, which two letters side by side don't. */
    private fun isClosed(square: Rect): Boolean {
        val reach = px(CORNER_PT)
        val columns = px(square.left)..px(square.right)
        val rows = px(square.top)..px(square.bottom)
        fun hasInk(x: Int, y: Int) = near(reach) { d -> near(reach) { isInk(x + d, y + it) } }
        val hasCorners = listOf(columns.first, columns.last).all { hasInk(it, rows.first) && hasInk(it, rows.last) }
        // On a crooked page the sides of a large square lean by more than this allows, but no letter is as large.
        if (!hasCorners || square.width > LETTER_PT) return hasCorners
        return listOf(columns.first, columns.last).all { x ->
            near(reach) { d -> rows.count { isInk(x + d, it) } >= rows.count() * SIDE_SHARE }
        } && listOf(rows.first, rows.last).all { y ->
            near(reach) { d -> columns.count { isInk(it, y + d) } >= columns.count() * SIDE_SHARE }
        }
    }

    /** Whether a line really runs under all of [columns], and not the tops of a row of letters. */
    private fun isUnbroken(rule: Rule, columns: IntRange) =
        columns.count { x -> near(1) { isInk(x, rule.rowAt(x) + it) } } >= columns.count() * SOLID_SHARE

    /** Open space on top of a frame or a bar, rather than on a line to write on. */
    private fun isAboveFrame(room: Room): Boolean {
        if (room.spot.isCell) return false
        if (room.spot.box.top * page.scale <= 1 || !isStraight(room)) return true
        val under = px(THICKEST_PT) + 1
        fun isInkUnder(x: Int, down: Int) = isInk(x, room.rule.rowAt(x) + down)
        fun goesDown(x: Int) = (under..px(FRAME_PT)).all { isInkUnder(x, it) }
        val columns = room.left..room.right
        val isBar = columns.count { x -> (1..under).all { isInkUnder(x, it) } } >= columns.count() * SOLID_SHARE
        return isBar || if (columns.count() >= page.width * ACROSS_SHARE) {
            // Nor is the empty foot of a page a line to write on, though one closes it.
            room.spot.box.height >= FOOT_PT || columns.any(::goesDown)
        } else {
            listOf(room.left, room.right).any { x -> near(px(2f)) { goesDown(x + it) } }
        }
    }

    /** The edge of a picture can pass for a line, but it bends. */
    private fun isStraight(room: Room): Boolean {
        val (start, end) = room.rule.rowAt(room.left) to room.rule.rowAt(room.right)
        val middle = room.rule.rowAt((room.left + room.right) / 2)
        return abs(middle - (start + end) / 2) <= px(BEND_PT) + (room.right - room.left) * BEND_SHARE
    }

    /** The space left at the end of several lines of print is only that; a label has one line, or two. */
    private fun isUnderParagraph(room: Room): Boolean {
        val columns = room.left..room.right
        val wide = columns.count()
        val top = (room.spot.box.height * page.scale).toInt()
        fun isInkAt(x: Int, up: Int) = isInk(x, room.rule.rowAt(x) - top - up)
        fun isLine(up: Int) = columns.count { isInkAt(it, up) || isInkAt(it, up + 1) } >= wide * SOLID_SHARE
        val shares = (0..px(PARAGRAPH_PT)).asSequence()
            .takeWhile { !isLine(it) }
            .map { up -> columns.count { isInkAt(it, up) } / wide.toFloat() }
        return room.spot.isCell && rowsOfPrint(shares, px(ROW_GAP_PT)) >= PARAGRAPH_ROWS
    }

    /**
     * The rest of a line that print stands on, on the [step] side, is no place to write. Unless that print asks for
     * something: a colon, the point before the cents, or a currency sign at the start of the cell.
     */
    private fun isAfterHeading(room: Room, step: Int): Boolean {
        val rule = room.rule
        val end = if (step < 0) room.left else room.right
        val edge = end + step * px(HEADING_PT)
        val isLineEnd = edge !in rule.first..rule.last || !isUnbroken(rule, min(end, edge)..max(end, edge))
        if (isLineEnd || isWall(end, step, room)) return false
        val print = (1..px(SIGN_REACH_PT)).map { end + it * step }.dropWhile { heightOf(it, rule) == 0 }
        val sign = print.takeWhile { heightOf(it, rule) > 0 || !isWall(it, step, room) }
        return !(sign.size < print.size && sign.size <= px(SIGN_PT)) && !isPoint(print, rule)
    }

    /** Whether an upright line, solid or dashed, stands beside column [end] with nothing close behind it. */
    private fun isWall(end: Int, step: Int, room: Room): Boolean {
        val rise = px(LINE_LIFT_PT)..px(min(room.spot.box.height, WALL_PT))
        val columns = (1..px(SIGN_REACH_PT)).map { end + it * step }.dropWhile { heightOf(it, room.rule) == 0 }
        val upright = columns.takeWhile { heightOf(it, room.rule) > 0 }
        val rows = upright.take(px(WALL_WIDTH_PT))
            .flatMap { x -> rise.filter { up -> isInk(x, room.rule.rowAt(x) - up) } }.distinct()
        // It starts at the line; a tall letter only starts where the print does.
        if (rows.size < rise.count() * WALL_GAPS || rows.min() > rise.first + px(1f)) return false
        val beyond = columns.drop(upright.size).takeWhile { heightOf(it, room.rule) == 0 }.size
        val isTall = rows.max() >= rise.last * SIDE_SHARE
        val isSolid = upright.any { x ->
            rise.count { up -> isInk(x, room.rule.rowAt(x) - up) } >= rise.count() * SOLID_SHARE
        }
        return isTall && isSolid || upright.size <= px(WALL_WIDTH_PT) && beyond >= px(WALL_GAP_PT)
    }

    private fun heightOf(column: Int, rule: Rule) =
        (px(LINE_LIFT_PT)..px(POINT_BAND_PT)).count { isInk(column, rule.rowAt(column) - it) }

    /** Whether the print in [columns], nearest first, starts with a colon, or a point with nothing behind it. */
    private fun isPoint(columns: List<Int>, rule: Rule): Boolean {
        val band = px(LINE_LIFT_PT)..px(POINT_BAND_PT)
        val inked = columns.map { x -> band.filter { isInk(x, rule.rowAt(x) - it) } }
        val glyph = inked.takeWhile { it.isNotEmpty() }
        if (glyph.isEmpty() || glyph.size > px(POINT_PT)) return false
        val rows = glyph.flatten().distinct().sorted()
        val dots = 1 + rows.zipWithNext().count { (row, next) -> next > row + 1 }
        val isAlone = inked.drop(glyph.size).take(px(POINT_GAP_PT)).all { it.isEmpty() }
        return rows.size <= dots * px(POINT_PT) && (dots == 2 || dots == 1 && isAlone)
    }

    private fun isInk(x: Int, y: Int) = page.isInk(x, y)

    private fun px(points: Float) = page.px(points)

    private companion object {
        const val PLAIN_ROOM_PT = 10f
        const val PLAIN_SQUARE_PT = 6.5f
        const val SQUARE_EDGE_PT = 2f
        const val CORNER_PT = 1f
        const val LETTER_PT = 11f
        const val BEND_PT = 1f
        const val BEND_SHARE = 0.01f
        const val PLAIN_LINE_PT = 24f
        const val FRAME_PT = 9f
        const val HEADING_PT = 8f
        const val WALL_PT = 13f
        const val WALL_WIDTH_PT = 1.5f
        const val WALL_GAPS = 0.4f
        const val WALL_GAP_PT = 2f
        const val ACROSS_SHARE = 0.75f
        const val FOOT_PT = 30f
        const val PARAGRAPH_PT = 70f
        const val PARAGRAPH_ROWS = 3
        const val ROW_GAP_PT = 6f
        const val SIGN_PT = 9f
        const val SIGN_REACH_PT = 14f
        const val POINT_PT = 4f
        const val POINT_GAP_PT = 4f
        const val POINT_BAND_PT = 8f
        const val SIDE_SHARE = 0.85f
        const val THICKEST_PT = 3f
        const val SOLID_SHARE = 0.9f
        const val LINE_LIFT_PT = 1.5f
    }
}

/** Rows of print in [shares], the inked part of each row of pixels, up to a gap wider than [widestGap]. */
private fun rowsOfPrint(shares: Sequence<Float>, widestGap: Int): Int {
    var rows = 0
    var isInRow = false
    var gap = 0
    for (share in shares) {
        val isPrint = share >= PRINT_ROW_SHARE
        if (isPrint && !isInRow) rows++
        isInRow = isPrint || isInRow && share > SPECKS
        gap = if (isInRow) 0 else gap + 1
        if (gap > widestGap) break
    }
    return rows
}

private const val PRINT_ROW_SHARE = 0.08f
private const val SPECKS = 0.02f
