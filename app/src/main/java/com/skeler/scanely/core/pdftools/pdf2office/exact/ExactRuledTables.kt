/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2office.exact

import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox

/**
 * Tables from a page's ruling lines ([ExactRules]): the rules give the grid, the text fills it.
 * Where a stretch between two rules holds several lines, [ExactTableGrid.rows] says which are rows
 * and which are a cell's wrapped text. Cells merge where the rule between them is missing.
 */
internal object ExactRuledTables {

    /** A cell's text continues into the row below when its next line is this close, in line heights. */
    private const val STRADDLE_LINES = 1.5f

    /** Rows below the first that are one box across the grid: this many make the grid a form. */
    private const val MIN_FORM_BOXES = 3

    /** A grid is a table when at least this many of its cells hold text. */
    private const val MIN_CELLS = 2
    private const val HALF = 0.5f

    class Found(val table: ExactTable, val segments: Set<Segment>)

    private class Draft(val lines: List<GridLine>, val groups: List<IntRange>, val band: Int, val box: LayoutBox)

    /**
     * The tables [grid] holds, with the segments each took from [segments]; none when it holds no table.
     *
     * [sections] (a reader of the text, pdf2md): a row that is one cell across the whole grid (a section
     * title, a note) is text between tables, not a row, so the grid is cut there and each part is a table
     * of its own. A ruled grid stays a table even when it looks like a form: its boxes keep each label with
     * its value, which flowing text would not. Without it (the Office writers, measured) the grid is one
     * table or, when it is a form, none.
     */
    fun tables(grid: RuledGrid, segments: List<Segment>, pageHeightPt: Float, sections: Boolean): List<Found> {
        val xs = grid.xs
        val (merged, all) = rows(grid, segments, pageHeightPt) ?: return emptyList()
        val columns = xs.size - 1
        if (!sections) return if (isForm(merged, columns)) emptyList() else listOf(found(merged, xs, all))
        val parts = ArrayList<MutableList<ExactTableRow>>()
        var current = ArrayList<ExactTableRow>()
        for (row in merged) {
            if (columns > 1 && row.cells.singleOrNull()?.span == columns) {
                if (current.isNotEmpty()) parts += current
                current = ArrayList()
            } else {
                current += row
            }
        }
        if (current.isNotEmpty()) parts += current
        // A cell holds its own pieces of a line that ran across columns: a part takes the page's segments in its rows.
        return parts.filter { part -> part.sumOf { row -> row.cells.count { it.lines.isNotEmpty() } } >= MIN_CELLS }
            .map { part ->
                val top = part.first().box.top
                val bottom = part.last().box.bottom
                found(part, xs, all.filter { (pageHeightPt - it.baselineV - it.sizePt * MIDDLE_EM) in top..bottom })
            }
    }

    private fun found(rows: List<ExactTableRow>, xs: List<Float>, taken: List<Segment>): Found {
        val widths = xs.zipWithNext { a, b -> b - a }
        val box = LayoutBox(xs.first(), rows.first().box.top, xs.last(), rows.last().box.bottom)
        val rtl = taken.count { it.rtl } > taken.size * HALF
        val size = taken.map { it.sizePt }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        return Found(ExactTable(rows, widths, box, size, rtl), taken.toSet())
    }

    /** The grid's rows, merged where rules are missing, and every segment they hold; null when too few cells hold text. */
    private fun rows(
        grid: RuledGrid,
        segments: List<Segment>,
        pageHeightPt: Float
    ): Pair<List<ExactTableRow>, List<Segment>>? {
        val xs = grid.xs
        val ys = grid.ys
        val inside = segments.filter { segment ->
            val middle = pageHeightPt - segment.baselineV - segment.sizePt * MIDDLE_EM
            val centre = (segment.u0 + segment.u1) / 2f
            middle > ys.first() && middle < ys.last() && centre > xs.first() && centre < xs.last()
        }
        if (inside.isEmpty()) return null
        val under = openBody(grid, segments, pageHeightPt)
        val lines = ExactTableGrid.lines(inside, xs, pageHeightPt)
        val drafts = ArrayList<Draft>()
        for (band in 0 until ys.size - 1) drafts += bandDrafts(grid, lines, band)
        if (under.isNotEmpty()) drafts += openDrafts(grid, under, pageHeightPt)
        val rows = drafts.map { ExactTableGrid.row(it.lines, it.groups, xs, it.box) }
        if (rows.sumOf { row -> row.cells.count { it.lines.isNotEmpty() } } < MIN_CELLS) return null
        return Merge(grid, rows).mergeDown(drafts) to inside + under
    }

    /**
     * A form, not a table: below its first row, several rows are a single labelled box across at least
     * half the grid (W-9's "Name of entity", "Address" boxes over the digit boxes of a tax number). A
     * data table's rows keep its columns; at most its header spans them. Forms stay positioned text.
     */
    private fun isForm(rows: List<ExactTableRow>, columns: Int): Boolean {
        if (columns < 2) return false
        val boxes = rows.drop(1).count { row ->
            row.cells.any { it.span > 1 && it.span * 2 >= columns && it.text.isNotBlank() }
        }
        return boxes >= MIN_FORM_BOXES
    }

    /** The rows under the grid's last rule: columns as the last ruled band has them. */
    private fun openDrafts(grid: RuledGrid, under: List<Segment>, pageHeightPt: Float): List<Draft> {
        val xs = grid.xs
        val groups = (0 until xs.size - 1).map { it..it }
        val body = ExactTableGrid.lines(under, xs, pageHeightPt)
        val box = LayoutBox(xs.first(), grid.ys.last(), xs.last(), body.last().baselinePt)
        return ExactTableGrid.rows(body, enclosed = false).map { Draft(it, groups, grid.ys.size - 1, box) }
    }

    /** The rows of one band between two horizontal grid lines. */
    private fun bandDrafts(grid: RuledGrid, lines: List<GridLine>, band: Int): List<Draft> {
        val xs = grid.xs
        val top = grid.ys[band]
        val bottom = grid.ys[band + 1]
        val bandLines = lines.filter {
            it.baselinePt - it.sizePt * MIDDLE_EM > top && it.baselinePt - it.sizePt * MIDDLE_EM <= bottom
        }
        val groups = grid.groups(band)
        val box = LayoutBox(xs.first(), top, xs.last(), bottom)
        val rows = if (grid.closed(band)) listOf(bandLines) else ExactTableGrid.rows(bandLines, enclosed = true)
        if (rows.isNotEmpty() && bandLines.isNotEmpty()) return rows.map { Draft(it, groups, band, box) }
        // A band with no text is a row of its own only where the rules show one (a spacer row).
        val spacer = grid.hasVerticals && bottom - top > ExactRules.SNAP_PT
        return if (spacer) listOf(Draft(emptyList(), groups, band, box)) else emptyList()
    }

    /**
     * The text under the grid's last rule that is still the table: a table ruled only around its
     * header runs on below it, to the foot of the page when it continues on the next one. Lines
     * are taken while they keep to the columns (none runs across a column edge) and follow closely;
     * what is left at the end in a single column with no row after it is a note, not a row.
     */
    private fun openBody(grid: RuledGrid, segments: List<Segment>, pageHeightPt: Float): List<Segment> {
        val xs = grid.xs
        if (grid.hasVerticals || xs.size < MIN_OPEN_EDGES) return emptyList()
        val below = segments.filter { pageHeightPt - it.baselineV - it.sizePt * MIDDLE_EM >= grid.ys.last() }
            .groupBy { it.baselineV }.toSortedMap(compareByDescending { it }).values.toList()
        val taken = ArrayList<List<Segment>>()
        var last = grid.ys.last()
        for (line in below) {
            val baseline = pageHeightPt - line.first().baselineV
            val size = line.maxOf { it.sizePt }
            if (!keepsToColumns(line, xs) || baseline - last > size * OPEN_ROW_GAP_EM) break
            taken += line
            last = baseline
        }
        while (taken.isNotEmpty() && columnsOf(taken.last(), xs) < 2) taken.removeAt(taken.lastIndex)
        return taken.flatten()
    }

    private fun keepsToColumns(line: List<Segment>, xs: List<Float>): Boolean = line.all { segment ->
        segment.u0 > xs.first() - ExactRules.SNAP_PT && segment.u1 < xs.last() + ExactRules.SNAP_PT &&
            xs.subList(1, xs.size - 1).none { ExactRules.runsAcross(segment, it) }
    }

    private fun columnsOf(line: List<Segment>, xs: List<Float>): Int =
        line.flatMap { it.tokens }.map { ExactTableGrid.column((it.u0 + it.u1) / 2f, xs) }.distinct().size

    /** As [LayoutTables]' row gap: a line further below than this starts something else. */
    private const val OPEN_ROW_GAP_EM = 2.5f

    /** An open body needs columns to keep to: at least one inner column edge. */
    private const val MIN_OPEN_EDGES = 3

    private class Merge(private val grid: RuledGrid, private val rows: List<ExactTableRow>) {
        private val cells = rows.map { it.cells.toMutableList() }

        /** The cell that holds a merged cell's text: (row, index in that row). */
        private val owners = HashMap<Pair<Int, Int>, Pair<Int, Int>>()

        /**
         * Cells merged with the cell above: the same columns in the next band with no rule between. In a
         * grid with vertical rules a missing rule is a merged cell, unless the cell's side rules end
         * there; in a table ruled only across, it is one when the text runs on over the missing rule
         * (a header beside a two-level header).
         */
        fun mergeDown(drafts: List<Draft>): List<ExactTableRow> {
            for (r in 0 until rows.size - 1) {
                val upper = drafts[r]
                val lower = drafts[r + 1]
                if (lower.band == upper.band) continue
                upper.groups.forEachIndexed { c, group ->
                    val below = lower.groups.indexOf(group)
                    if (below >= 0) join(r, c, below, group, grid.ys[lower.band])
                }
            }
            return rows.mapIndexed { r, row -> ExactTableRow(cells[r], row.box, row.fontSize, row.linePt) }
        }

        /** Cell [c] of row [r] continues into cell [below] of the next row, unless a rule at [y] separates them. */
        private fun join(r: Int, c: Int, below: Int, group: IntRange, y: Float) {
            val x = (grid.xs[group.first] + grid.xs[group.last + 1]) / 2f
            // Side borders drawn cell by cell end where the two cells meet: two cells, no rule between.
            val sides = grid.verticalBreakAt(grid.xs[group.first], y) ||
                grid.verticalBreakAt(grid.xs[group.last + 1], y)
            if (grid.horizontalAt(y, x) || sides) return
            val (ownerRow, ownerCell) = owners[r to c] ?: (r to c)
            val above = cells[ownerRow][ownerCell]
            val under = cells[r + 1][below]
            if (!grid.hasVerticals && !straddles(ownerRow, above, r + 1, under)) return
            val shift = rows[r + 1].firstBaselinePt - rows[ownerRow].firstBaselinePt
            val lines = above.lines + under.lines.map { ExactCellLine(it.segments, it.dropPt + shift) }
            cells[ownerRow][ownerCell] =
                ExactTableCell(lines.flatMap { it.segments }, lines, above.span, CellMerge.RESTART)
            cells[r + 1][below] = ExactTableCell(emptyList(), emptyList(), under.span, CellMerge.CONTINUE)
            owners[(r + 1) to below] = ownerRow to ownerCell
        }

        private fun straddles(
            upperRow: Int,
            upper: ExactTableCell,
            lowerRow: Int,
            lower: ExactTableCell
        ): Boolean {
            val last = upper.lines.lastOrNull() ?: return false
            val next = lower.lines.firstOrNull() ?: return false
            val gap = rows[lowerRow].firstBaselinePt + next.dropPt - (rows[upperRow].firstBaselinePt + last.dropPt)
            return gap <= rows[lowerRow].linePt * STRADDLE_LINES
        }
    }

    /** A line's middle is about this far above its baseline, in text sizes. */
    private const val MIDDLE_EM = 0.3f
}
