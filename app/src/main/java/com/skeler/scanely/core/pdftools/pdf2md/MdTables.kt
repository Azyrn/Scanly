/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink
import com.skeler.scanely.core.pdftools.pdf2office.exact.CellMerge
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTable

/** One cell: its lines, how many columns it covers, and whether it continues the cell above it. */
internal class MdCell(val lines: List<MdLine>, val colSpan: Int, val merge: CellMerge)

/** A table found by [com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTables], in points from the page's top left. */
internal class MdTable(
    val rows: List<List<MdCell>>,
    val columns: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Column edges from the left, for telling whether a table on the next page continues this one. */
    val edges: List<Float>
) {
    /** Rows of text without emphasis, as compared when a table runs on to another page. */
    fun rowTexts(row: Int): List<String> = rows[row].map { cell -> cell.lines.joinToString(" ") { it.text }.trim() }

    /** This table with [more]'s rows below its own; [skip] of them repeat this table's header rows. */
    fun joined(more: MdTable, skip: Int): MdTable =
        MdTable(rows + more.rows.drop(skip), maxOf(columns, more.columns), left, top, right, bottom, edges)

    companion object {
        fun of(table: ExactTable, pageHeight: Float, links: List<PdfiumLink>): MdTable {
            val rows = table.rows.map { row ->
                // A right-to-left table's cells run from the right, so its first column is the rightmost.
                (if (table.rtl) row.cells.reversed() else row.cells).map { cell ->
                    val lines = cell.lines.flatMap { it.segments }.filter { it.tokens.isNotEmpty() }
                        .map { MdLines.line(it, pageHeight, links) }
                    MdCell(lines, cell.span, cell.merge)
                }
            }
            val edges = table.columnWidthsPt.runningFold(table.box.left) { a, w -> a + w }
            return MdTable(rows, table.columns, table.box.left, table.box.top, table.box.right, table.box.bottom, edges)
        }
    }
}

/**
 * Columns the alignment detector left joined. It draws column edges where whole lines stand apart, so
 * a name and its right-aligned number ("Jagger 23.0") a word space or two apart stay one cell. Inside
 * a column, a vertical strip that the rows' text leaves empty, with text on both sides of it in most
 * rows, is a column edge too (the "stream" reading of camelot and pdfplumber's text strategy). A row
 * whose text runs over the strip (a group header above both columns) keeps one cell across them.
 */
internal object MdChannels {

    fun split(table: MdTable): MdTable {
        if (table.rows.size < MIN_ROWS) return table
        var current = table
        var column = 0
        while (column < current.columns) {
            val cut = channel(current, column)
            if (cut == null) column++ else current = splitColumn(current, column, cut)
        }
        return current
    }

    /** The cell starting at [column] in [row] when it covers that column alone. */
    private fun single(row: List<MdCell>, column: Int): MdCell? {
        var at = 0
        for (cell in row) {
            if (at == column) return cell.takeIf { it.colSpan == 1 }
            at += cell.colSpan
            if (at > column) return null
        }
        return null
    }

    private fun channel(table: MdTable, column: Int): Float? {
        val cells = table.rows.mapNotNull { single(it, column) }
            .filter { cell -> cell.lines.any { it.spans.isNotEmpty() } }
        if (cells.size < MIN_ROWS || cells.any { cell -> cell.lines.any { it.rtl } }) return null
        val intervals = cells.map { cell -> cell.lines.flatMap { it.spans }.map { it.x0 to it.x1 } }
        val size = cells.flatMap { c -> c.lines.map { it.sizePt } }.sorted().let { it[it.size / 2] }
        val left = intervals.minOf { row -> row.minOf { it.first } }
        val right = intervals.maxOf { row -> row.maxOf { it.second } }
        // Every edge where some span starts or ends is a candidate border of an empty strip.
        return widestChannel(intervals, size, left, right)
    }

    private fun widestChannel(
        intervals: List<List<Pair<Float, Float>>>,
        size: Float,
        left: Float,
        right: Float
    ): Float? {
        val xs = intervals.flatten().flatMap { listOf(it.first, it.second) }.filter { it > left && it < right }.sorted()
        var best: Float? = null
        var bestWidth = Float.NEGATIVE_INFINITY
        for (i in 0 until xs.size - 1) {
            val a = xs[i]
            val b = xs[i + 1]
            val width = b - a
            if (width < size * MIN_CHANNEL_EM || width <= bestWidth) continue
            val mid = (a + b) / 2
            if (mid > left && mid < right && supported(intervals, a, b)) {
                best = mid
                bestWidth = width
            }
        }
        return best
    }

    private fun supported(intervals: List<List<Pair<Float, Float>>>, a: Float, b: Float): Boolean {
        val crossing = intervals.count { row -> row.any { it.first < b && it.second > a } }
        val bothSides = intervals.count { row -> row.any { it.second <= a } && row.any { it.first >= b } }
        return crossing <= intervals.size * MAX_CROSSING && bothSides >= intervals.size * MIN_BOTH_SIDES
    }

    private fun splitColumn(table: MdTable, column: Int, x: Float): MdTable {
        val rows = table.rows.map { row ->
            val out = ArrayList<MdCell>()
            var at = 0
            for (cell in row) {
                val covers = column in at until at + cell.colSpan
                at += cell.colSpan
                if (!covers) {
                    out += cell
                } else if (cell.colSpan > 1 || cell.lines.any { line -> line.spans.any { it.x0 < x && it.x1 > x } }) {
                    out += MdCell(cell.lines, cell.colSpan + 1, cell.merge)
                } else {
                    out += MdCell(cell.lines.mapNotNull { it.part(x, leftSide = true) }, 1, cell.merge)
                    out += MdCell(cell.lines.mapNotNull { it.part(x, leftSide = false) }, 1, cell.merge)
                }
            }
            out
        }
        val edges = (table.edges + x).sorted()
        return MdTable(rows, table.columns + 1, table.left, table.top, table.right, table.bottom, edges)
    }

    /** The line's spans on one side of x, as a line of its own; null when none is there. */
    private fun MdLine.part(x: Float, leftSide: Boolean): MdLine? {
        val kept = spans.filter { ((it.x0 + it.x1) / 2 < x) == leftSide }
        if (kept.isEmpty()) return null
        val first = kept.first().let {
            MdSpan(it.text, it.bold, it.italic, it.mono, it.link, false, it.x0, it.x1, it.sizePt)
        }
        val all = listOf(first) + kept.drop(1)
        return MdLine(all, all.minOf { it.x0 }, top, all.maxOf { it.x1 }, bottom, baseline, sizePt, rtl, rotated, mcid)
    }

    private const val MIN_ROWS = 3
    private const val MIN_CHANNEL_EM = 0.5f
    private const val MAX_CROSSING = 0.3f
    private const val MIN_BOTH_SIDES = 0.6f
}
