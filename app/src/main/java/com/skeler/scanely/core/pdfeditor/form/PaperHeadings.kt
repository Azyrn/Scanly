/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.tan

/**
 * Columns that no line divides, though each has a heading of its own on top. Their rows can be exactly level, so the
 * places alone look the same as a page that is filled in row by row.
 */
internal class PaperHeadings(
    private val page: PaperPage,
    fields: List<PaperField>,
    isRightToLeft: Boolean
) {
    private val lean = leanOf(fields)

    /** Turns a page read from the right around, so that each column starts at its lowest place across. */
    private val way = if (isRightToLeft) -1f else 1f
    private val rows = rowsOf(fields.map(::Place))
    private val printAbove = rows.indices.map { lazy { linesAbove(it) } }

    fun find(): List<PaperDivider> {
        val found = mutableListOf<Block>()
        rows.forEachIndexed { index, row ->
            // The cells of a table have no room between them.
            val pairs = row.filterNot { it.field.isSquare }.zipWithNext().filter { (one, next) ->
                next.labelStart - one.end >= GAP_PT
            }
            pairs.forEach { (one, next) ->
                val block = blockAround(index, one, next)
                val isNew = found.none { index in it.rows && abs(it.gutter - block.gutter) <= SLACK_PT }
                if (isNew && block.rows.count() > 1 && isHeaded(block)) found += block
            }
        }
        return found.map { block ->
            val bottom = rows[block.rows.last].maxOf { it.foot }
            PaperDivider(onPage(block.gutter, rows[block.rows.first].minOf { it.top }), onPage(block.gutter, bottom))
        }
    }

    /** The rows around row [index] that keep the gap between [one] and [next] open, with nothing printed between them. */
    private fun blockAround(index: Int, one: Place, next: Place): Block {
        val gutter = (one.end + next.labelStart) / 2
        val labelLines = if (one.hasLabel) 0 else 1
        fun isOpen(row: Int) = rows[row].none { it.labelStart < gutter && it.end > gutter }
        fun follows(row: Int) = isOpen(row) && isOpen(row - 1) && isNext(row, labelLines)
        val first = (index downTo 1).firstOrNull { !follows(it) } ?: 0
        val last = (index + 1..rows.lastIndex).firstOrNull { !follows(it) } ?: rows.size
        return Block(gutter, first until last)
    }

    private fun isNext(row: Int, labelLines: Int) =
        rows[row].first().foot - rows[row - 1].first().foot < APART_PT && printAbove[row].value.size <= labelLines

    /** Whether both sides of [block] have a heading that stands over that side, on one line. */
    private fun isHeaded(block: Block): Boolean {
        val (before, after) = block.rows.flatMap { rows[it] }.filterNot { it.field.isSquare }
            .partition { it.end < block.gutter }
        val line = if (minOf(before.size, after.size) < 2) null else headingLine(block, before + after)
        // The columns next to the gap, where there are more than two.
        val near = before.filter { place -> before.none { it.isLevelWith(place) && it.end > place.end } }
        val far = after.filter { place -> after.none { it.isLevelWith(place) && it.start < place.start } }
        val heading = line?.lastOrNull { it.start < block.gutter }
        val other = line?.firstOrNull { it.start >= block.gutter }
        return heading != null && other != null && heading.endInclusive < block.gutter &&
            heading.isOver(near) && other.isOver(far)
    }

    /** The print where a heading of [block] would be; without labels beside [fields] theirs is right on top of them. */
    private fun headingLine(block: Block, fields: List<Place>): List<ClosedFloatingPointRange<Float>>? {
        val lines = printAbove[block.rows.first].value
        return when (fields.count { it.hasLabel }) {
            fields.size -> lines.lastOrNull()
            0 -> lines.dropLast(1).lastOrNull()
            else -> null
        }
    }

    private fun Place.isLevelWith(other: Place) = abs(foot - other.foot) <= ROW_PT

    private fun ClosedFloatingPointRange<Float>.isOver(column: List<Place>): Boolean {
        val from = column.minOf { it.labelStart }
        val to = column.maxOf { it.end }
        // A column can be wider than its lines, and its heading is then in the middle of the column.
        val offCentre = abs((start + endInclusive) - (from + to)) / 2
        return abs(start - from) <= SLACK_PT || offCentre <= maxOf(SLACK_PT, (to - from) * CENTRE_SHARE)
    }

    /** The lines of print between row [index] and the one above it, each as its pieces with wide gaps between. */
    private fun linesAbove(index: Int): List<List<ClosedFloatingPointRange<Float>>> {
        val bottom = rows[index].minOf { it.top }
        val above = rows.getOrNull(index - 1)?.maxOf { it.foot + LINE_LIFT_PT } ?: 0f
        val top = maxOf(above, bottom - APART_PT, 0f)
        val across = (0 until page.width).map { it / page.scale }
        val height = ((bottom - top) * page.scale).toInt()
        val ink = Array(maxOf(height, 0)) { BooleanArray(across.size) }
        val tile = page.px(TILE_PT)
        for (x in across.indices) {
            for (y in ink.indices) {
                val at = Offset(across[x], top + y / page.scale + across[x] * lean) * page.scale
                if (y % tile == 0) page.lookAt(at.x.toInt(), at.y.toInt().coerceIn(0, page.height - 1))
                ink[y][x] = page.isInk(at.x.toInt(), at.y.toInt())
            }
        }
        val lines = mutableListOf<MutableList<Int>>()
        ink.indices.filter { y -> ink[y].any { it } }.forEach { y ->
            if (lines.lastOrNull()?.last() == y - 1) lines.last() += y else lines += mutableListOf(y)
        }
        // Thinner than print is a line across the page.
        return lines.filter { it.size >= page.px(LEAST_PRINT_PT) }.map { line ->
            val columns = across.indices.filter { x -> line.any { y -> ink[y][x] } }
            piecesOf(columns.map { acrossAt(it, top + line[0] / page.scale) })
        }
    }

    private fun acrossAt(x: Int, y: Float) = (x / page.scale + y * lean) * way

    private fun piecesOf(across: List<Float>): List<ClosedFloatingPointRange<Float>> {
        val pieces = mutableListOf<ClosedFloatingPointRange<Float>>()
        across.sorted().forEach { x ->
            val last = pieces.lastOrNull()
            if (last != null && x - last.endInclusive < GAP_PT) {
                pieces[pieces.lastIndex] = last.start..x
            } else {
                pieces += x..x
            }
        }
        return pieces
    }

    private fun rowsOf(places: List<Place>): List<List<Place>> {
        val rows = mutableListOf<MutableList<Place>>()
        places.sortedBy { it.foot }.forEach { place ->
            val row = rows.lastOrNull()?.takeIf { place.foot - it.first().foot <= ROW_PT }
            if (row != null) row += place else rows += mutableListOf(place)
        }
        return rows.map { row -> row.sortedBy { it.start }.also(::findLabels) }
    }

    /** Where the label before each field of [row] starts, after the field before it. */
    private fun findLabels(row: List<Place>) = row.forEachIndexed { index, place ->
        val from = row.getOrNull(index - 1)?.let { it.end + EDGE_PT } ?: (place.start - REACH_PT)
        val label = (0..((place.start - EDGE_PT - from) * page.scale).toInt()).filter { step ->
            val at = onPage(from + step / page.scale, place.foot) * page.scale
            val (x, y) = at.x.toInt() to at.y.toInt()
            if (step % page.px(TILE_PT) == 0) {
                page.lookAt(x.coerceIn(0, page.width - 1), y.coerceIn(0, page.height - 1))
            }
            (page.px(LINE_LIFT_PT) / 2..page.px(PRINT_PT)).any { page.isInk(x, y - it) }
        }
        if (label.size >= page.px(LETTERS_PT)) {
            place.hasLabel = true
            place.labelStart = from + label.first() / page.scale
        }
    }

    private fun onPage(across: Float, level: Float): Offset {
        val x = across * way - level * lean
        return Offset(x, level + x * lean)
    }

    /** The rows [rows] on both sides of a gap at [gutter]. */
    private class Block(val gutter: Float, val rows: IntRange)

    /** A field as it would stand on a page that is level and read from the left. */
    private inner class Place(val field: PaperField) {
        private val corner = field.box.bottomLeft
        private val left = corner.x + corner.y * lean
        private val right = left + field.box.width
        val foot = corner.y - corner.x * lean
        val top = foot - maxOf(if (field.cells.first().isCell) field.box.height + EDGE_PT else 0f, ROOM_PT)
        val start = minOf(left * way, right * way)
        val end = maxOf(left * way, right * way)
        var labelStart = start
        var hasLabel = false
    }

    private companion object {
        const val ROW_PT = 5f
        const val EDGE_PT = 3f
        const val REACH_PT = 200f
        const val LETTERS_PT = 6f
        const val LINE_LIFT_PT = 4f
        const val PRINT_PT = 8f
        const val ROOM_PT = 13f
        const val APART_PT = 60f
        const val TILE_PT = 14f
        const val GAP_PT = 10f
        const val SLACK_PT = 12f
        const val CENTRE_SHARE = 0.15f
        const val LEAST_PRINT_PT = 3.5f

        fun leanOf(fields: List<PaperField>): Float {
            val leans = fields.filterNot { it.isSquare }.map { it.cells.first().tiltDegrees }.sorted()
            return tan(Math.toRadians(leans.getOrElse(leans.size / 2) { 0f }.toDouble())).toFloat()
        }
    }
}
