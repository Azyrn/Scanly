/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import com.skeler.scanely.core.pdftools.pdf2office.exact.CellMerge
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import kotlin.math.abs

/**
 * Tables drawn with neither rules nor wide gaps between line segments: columns of figures set a few
 * spaces apart ("$448   $427   7%   5%"), which the page reads as one line. Read the way camelot's
 * "stream" mode and pdfplumber's text strategy read them, from word boxes: rows that sit close
 * together and mostly hold separate groups of words, and vertical strips that (almost) no row's words
 * cross. Runs before the reading order, which would otherwise read such columns one after another.
 *
 * A row whose words cross a strip (a group heading over two columns) keeps one cell across them; a
 * row of a single short group ("Revenue:") between table rows is a row of the table. Prose, code and
 * mixed sizes are left alone.
 */
internal object MdStream {

    class Found(val table: MdTable, val lines: List<MdLine>, val outside: List<MdLine> = emptyList())

    private class Row(val lines: List<MdLine>) {
        val spans: List<MdSpan> = lines.flatMap { it.spans }.sortedBy { it.x0 }
        val baseline: Float = lines.map { it.baseline }.average().toFloat()
        val size: Float = lines.maxOf { it.sizePt }

        /** Word groups: spans closer than [GROUP_GAP_EM] are one group. */
        val groups: Int by lazy {
            var count = if (spans.isEmpty()) 0 else 1
            for (i in 1 until spans.size) if (spans[i].x0 - spans[i - 1].x1 >= size * GROUP_GAP_EM) count++
            count
        }
        fun near(before: Row): Boolean =
            baseline - before.baseline <= before.size * MAX_ROW_PITCH_EM && abs(
                size - before.size
            ) <= before.size * SIZE_SLACK

        val words: Int get() = spans.sumOf { s -> s.text.split(' ').count { it.isNotBlank() } }
    }

    fun needsRegions(layout: ExactPageLayout): Boolean {
        if (layout.unconfirmedTables || layout.tables.isNotEmpty()) return true
        val lines = layout.blocks.flatMap { it.lines }.sortedBy { it.baselineV }
        var count = 0
        for ((i, line) in lines.withIndex()) {
            val previous = lines.getOrNull(i - 1)
            val sameRow = previous != null && line.baselineV - previous.baselineV < line.sizePt * SAME_ROW_EM
            val gap = line.tokens.zipWithNext().any { (a, b) -> b.u0 - a.u1 >= line.sizePt * GROUP_GAP_EM }
            if (line.angleDeg != 0 || sameRow || gap) count++
            if (count >= MIN_ROWS) return true
        }
        return false
    }

    fun region(lines: List<MdLine>, region: LayoutBox): Found? {
        val band = lines.filter { line ->
            !line.rtl && line.spans.isNotEmpty() && line.left < region.right && line.right > region.left &&
                (line.top + line.bottom) / 2 in region.top..region.bottom
        }
        val angle = band.groupBy { it.angleDeg }.maxByOrNull { (_, group) -> group.sumOf { it.letters } }?.key
            ?: return null
        return when (angle) {
            0 -> upright(band, region)
            QUARTER_TURN, -QUARTER_TURN, THREE_QUARTER_TURN -> sideways(band, region, angle)
            else -> null
        }
    }

    private fun upright(band: List<MdLine>, region: LayoutBox): Found? {
        val inside = ArrayList<MdLine>()
        val original = ArrayList<MdLine>()
        val outside = ArrayList<MdLine>()
        for (line in band.filter { !it.rotated }) {
            val (kept, remainder) = line.spans.partition { (it.x0 + it.x1) / 2 in region.left..region.right }
            if (kept.isEmpty()) continue
            original += line
            inside += if (remainder.isEmpty()) line else line.withSpans(kept)
            for (side in remainder.groupBy { it.x1 <= kept.first().x0 }.values) outside += line.withSpans(side)
        }
        val grid = table(rows(inside), confirmed = true)?.table ?: return null
        return Found(grid, original, outside)
    }

    private fun sideways(band: List<MdLine>, region: LayoutBox, angle: Int): Found? {
        val turned = band.filter { it.angleDeg == angle && (it.left + it.right) / 2 in region.left..region.right }
        val normalized = turned.map { line ->
            val baseline = if (angle == QUARTER_TURN) {
                line.right - line.sizePt * MdLines.DESCENT
            } else {
                -line.left - line.sizePt * MdLines.DESCENT
            }
            MdLine(
                line.spans, line.spans.first().x0, baseline - line.sizePt * MdLines.ASCENT, line.spans.last().x1,
                baseline + line.sizePt * MdLines.DESCENT, baseline, line.sizePt, false, false, line.mcid
            )
        }
        val grid = table(rows(normalized), confirmed = true)?.table ?: return null
        return Found(
            MdTable(grid.rows, grid.columns, region.left, region.top, region.right, region.bottom, grid.edges),
            turned
        )
    }

    fun find(lines: List<MdLine>): List<Found> {
        val candidates = lines.filter { it.streamCandidate() }
        val rows = rows(candidates)
        val found = ArrayList<Found>()
        var block = ArrayList<Row>()
        fun close() {
            table(block)?.let { found += it }
            block = ArrayList()
        }
        for (row in rows) {
            val last = block.lastOrNull()
            val fits = row.groups >= 2 || row.words <= HEADER_WORDS
            if (last != null && (!row.near(last) || !fits)) close()
            if (fits) block += row
        }
        close()
        return found
    }

    /** Lines on one baseline, top first. */
    private fun rows(lines: List<MdLine>): List<Row> {
        val sorted = lines.sortedBy { it.baseline }
        val rows = ArrayList<Row>()
        var current = ArrayList<MdLine>()
        for (line in sorted) {
            val first = current.firstOrNull()
            if (first != null && line.baseline - first.baseline > first.sizePt * SAME_ROW_EM) {
                rows += Row(current)
                current = ArrayList()
            }
            current += line
        }
        if (current.isNotEmpty()) rows += Row(current)
        return rows
    }

    private fun table(block: List<Row>, confirmed: Boolean = false): Found? {
        // Trim single-group rows from the ends: a table starts and ends with rows of its columns.
        val rows = if (confirmed) block else block.dropWhile { it.groups < 2 }.dropLastWhile { it.groups < 2 }
        if (rows.count { it.groups >= 2 } < MIN_ROWS) return null
        val size = rows.map { it.size }.sorted()[rows.size / 2]
        // The layout model already says a region is a table: its strips keep Channels.inRegion's lower bar, measured
        // better there than the stream table's global choice (63.2% against 62.5% of table_tests).
        val grouped = rows.filter { it.groups >= 2 }.map { row -> MdColumns.Words(row.spans.map { it.x0 to it.x1 }) }
        val channels = if (confirmed) Channels.inRegion(bodyRows(rows, size), size) else MdColumns.cuts(grouped, size)
        if (channels.isEmpty()) return null
        val left = rows.minOf { r -> r.spans.first().x0 }
        val right = rows.maxOf { r -> r.spans.last().x1 }
        val edges = listOf(left) + channels + right
        val columns = edges.size - 1
        val cells = rows.map { row -> Cells.place(row, edges, size) }
        if (!Cells.tabular(cells, columns, confirmed)) return null
        val physical = cells.zip(rows).map { (rowCells, row) -> Cells.toRow(rowCells, row, columns) }
        val tableRows = if (confirmed) Cells.joinWrapped(physical, rows) else physical
        val top = rows.first().lines.minOf { it.top }
        val bottom = rows.last().lines.maxOf { it.bottom }
        return Found(MdTable(tableRows, columns, left, top, right, bottom, edges), rows.flatMap { it.lines })
    }

    /**
     * [rows] without their leading group headers: a header over several columns, wrapped onto two lines
     * ("Chinese / experimenter" over "Divided | Full"), must not veto the cut under it. A leading row is one when
     * it crosses a strip most rows keep clear (MdColumns.body) and has fewer word groups than the body rows have
     * columns; a header row with one label per column votes. Rows further down are data and always vote.
     */
    private fun bodyRows(rows: List<Row>, size: Float): List<Row> {
        val words = rows.map { row -> MdColumns.Words(row.spans.map { it.x0 to it.x1 }) }
        val body = MdColumns.body(words, size).toHashSet()
        val first = words.indexOfFirst { it in body }
        if (first <= 0) return rows
        val groups = rows.drop(first).map { it.groups }.sorted()
        val median = groups[groups.size / 2]
        val headers = rows.take(first).takeWhile { it.groups < median }.size
        return rows.drop(headers)
    }

    private object Cells {
        fun tabular(cells: List<List<Pair<Int, List<MdSpan>>>>, columns: Int, confirmed: Boolean): Boolean {
            val words = cells.flatten().groupBy({ it.first }, { cell ->
                cell.second.sumOf { s -> s.text.split(' ').count(String::isNotBlank) }
            }).mapValues { (_, counts) -> counts.filter { it > 0 }.sorted() }
            if (!confirmed) {
                val filled = (0 until columns).map { c ->
                    cells.count { row -> row.any { it.first == c && it.second.isNotEmpty() } }
                }
                if (filled.any { it < cells.size * MIN_FILLED } || proseColumns(cells, columns)) return false
            }
            val counts = words.values.flatten().sorted()
            val shortColumn = words.values.any { it.isNotEmpty() && it[it.size / 2] <= SHORT_CELL_WORDS }
            return counts.isNotEmpty() && counts[counts.size / 2] <= MAX_CELL_WORDS && shortColumn
        }

        private fun proseColumns(cells: List<List<Pair<Int, List<MdSpan>>>>, columns: Int): Boolean {
            return (0 until columns).any { c ->
                val column = cells.mapNotNull { row ->
                    row.firstOrNull { it.first == c }?.second?.takeIf { it.isNotEmpty() }
                }
                val wrapped = column.zipWithNext().count { (a, b) ->
                    val end = a.last().text.lastOrNull()
                    val start = b.first().text.firstOrNull()
                    start?.isLowerCase() == true && (end?.isLetter() == true || end == '-' || end == ',')
                }
                wrapped >= 2 && wrapped * 2 >= column.size - 1
            }
        }

        fun joinWrapped(physical: List<List<MdCell>>, rows: List<Row>): List<List<MdCell>> {
            val joined = ArrayList<List<MdCell>>()
            for ((i, cells) in physical.withIndex()) {
                val last = joined.lastOrNull()
                val continuation = last != null && joined.size >= 2 && cells.first().lines.isEmpty() &&
                    last.first().lines.isNotEmpty() &&
                    rows[i].baseline - rows[i - 1].baseline < rows[i].size * 1.6f &&
                    continuesCells(cells, last)
                if (continuation) {
                    joined[joined.lastIndex] = cells.mapIndexed { c, cell ->
                        MdCell(last[c].lines + cell.lines, cell.colSpan, cell.merge)
                    }
                } else {
                    joined += cells
                }
            }
            return joined
        }

        private fun continuesCells(cells: List<MdCell>, last: List<MdCell>): Boolean =
            last.size == cells.size && cells.indices.all { c ->
                cells[c].colSpan == last[c].colSpan && (cells[c].lines.isEmpty() || last[c].lines.isNotEmpty())
            }

        /**
         * The row's spans by column, as (first column, spans) for every cell left to right: the row's runs of words
         * (spans no column edge separates) placed by [MdAlignment.align], the columns no run took left empty.
         */
        fun place(row: Row, edges: List<Float>, size: Float): List<Pair<Int, List<MdSpan>>> {
            val inner = edges.subList(1, edges.size - 1)
            val runs = ArrayList<MutableList<MdSpan>>()
            for (span in row.spans) {
                val last = runs.lastOrNull()?.last()
                if (last != null && inner.none { it > last.x1 && it < span.x0 }) {
                    runs.last() += span
                } else {
                    runs += mutableListOf(span)
                }
            }
            val ranges = MdAlignment.align(runs.map { it.first().x0 to it.maxOf { s -> s.x1 } }, edges, size)
            val out = ArrayList<Pair<Int, List<MdSpan>>>()
            var next = 0
            for ((run, range) in runs.zip(ranges)) {
                while (next < range.first) out += next++ to emptyList()
                if (range.first < next) {
                    out[out.lastIndex] = out.last().first to out.last().second + run
                } else {
                    out += range.first to run
                }
                next = maxOf(next, range.last + 1)
            }
            while (next < edges.size - 1) out += next++ to emptyList()
            return out
        }

        fun toRow(cells: List<Pair<Int, List<MdSpan>>>, row: Row, columns: Int): List<MdCell> {
            val reference = row.lines.first()
            return cells.mapIndexed { i, (first, spans) ->
                val next = cells.getOrNull(i + 1)?.first ?: columns
                val lines = if (spans.isEmpty()) {
                    emptyList()
                } else {
                    val firstSpan = spans.first().let { s ->
                        MdSpan(s.text, s.bold, s.italic, s.mono, s.link, false, s.x0, s.x1, s.sizePt)
                    }
                    val all = listOf(firstSpan) + spans.drop(1)
                    listOf(
                        MdLine(
                            all, all.first().x0, reference.top, all.last().x1, reference.bottom, reference.baseline,
                            reference.sizePt, false, false, reference.mcid
                        )
                    )
                }
                MdCell(lines, next - first, CellMerge.NONE)
            }
        }
    }

    private object Channels {
        private class Change(var words: Int = 0, var gaps: Int = 0)

        private fun columnEvents(rows: List<Row>, size: Float): Map<Float, Change> {
            val changes = sortedMapOf<Float, Change>()
            fun at(x: Float) = changes.getOrPut(x) { Change() }
            for (row in rows) {
                var end = Float.NEGATIVE_INFINITY
                for (span in row.spans) {
                    if (span.x1 <= end || span.x1 <= span.x0) continue
                    val start = maxOf(end, span.x0)
                    at(start).words++
                    at(span.x1).words--
                    if (end.isFinite() && span.x0 - end >= size * REGION_GAP_EM) {
                        at(end).gaps++
                        at(span.x0).gaps--
                    }
                    end = span.x1
                }
            }
            return changes
        }

        fun inRegion(rows: List<Row>, size: Float): List<Float> {
            val changes = columnEvents(rows, size)
            val cuts = ArrayList<Float>()
            var start = 0f
            var best = 0
            var bestStart = 0f
            var bestEnd = 0f
            var gaps = 0
            var crossed = 0
            val edges = changes.keys.toList()
            for ((i, x) in edges.withIndex()) {
                val change = changes.getValue(x)
                gaps += change.gaps
                crossed += change.words
                val score = support(gaps, crossed, rows.size)
                if (score > 0) {
                    if (best == 0) start = x
                    if (score > best) {
                        best = score
                        bestStart = x
                        bestEnd = edges[i + 1]
                    } else if (score == best && x == bestEnd) {
                        bestEnd = edges[i + 1]
                    }
                } else if (best > 0) {
                    if (x - start >= size * REGION_CHANNEL_EM) cuts += (bestStart + bestEnd) / 2
                    best = 0
                }
            }
            return cuts
        }

        private fun support(gaps: Int, crossed: Int, rowCount: Int): Int =
            if (gaps >= maxOf(2f, rowCount * REGION_MIN_GAP_SHARE) && crossed <= gaps * REGION_MAX_CROSSING_SHARE) {
                gaps - crossed * 2
            } else {
                0
            }
    }

    private const val QUARTER_TURN = 90
    private const val THREE_QUARTER_TURN = 270
    private const val REGION_MIN_GAP_SHARE = 0.25f
    private const val REGION_MAX_CROSSING_SHARE = 0.4f
    private const val REGION_GAP_EM = 0.65f
    private const val REGION_CHANNEL_EM = 0.45f
    private const val SAME_ROW_EM = 0.35f
    private const val GROUP_GAP_EM = 1.0f
    private const val MAX_ROW_PITCH_EM = 2.4f
    private const val SIZE_SLACK = 0.15f
    private const val HEADER_WORDS = 5
    private const val MIN_ROWS = 3
    private const val MIN_FILLED = 0.3f
    private const val MAX_CELL_WORDS = 4
    private const val SHORT_CELL_WORDS = 2
}

private fun MdLine.withSpans(kept: List<MdSpan>): MdLine =
    MdLine(kept, kept.first().x0, top, kept.last().x1, bottom, baseline, sizePt, rtl, rotated, mcid)

private fun MdLine.streamCandidate() = !rotated && !rtl && !allMono && spans.isNotEmpty()
