/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import kotlin.math.abs

/** Something placed on the page, in points from the top left: a line, a table, a picture. */
internal sealed class MdItem(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    class Text(val line: MdLine) : MdItem(line.left, line.top, line.right, line.bottom)
    class Grid(val table: MdTable) : MdItem(table.left, table.top, table.right, table.bottom)
    class Picture(val image: MdImage) : MdItem(image.left, image.top, image.right, image.bottom)

    val width: Float get() = right - left
    val row: Float get() = if (this is Text) line.baseline else top
}

/**
 * Reading order by recursive XY-cut. A region is cut into horizontal bands at every vertical gap;
 * consecutive bands that share a column gap (a vertical strip no item crosses) are read as one, so a
 * two-column passage is read column by column even where its paragraph gaps happen to line up, and an
 * item that spans the columns (a title, a wide figure) ends the passage. A band with a column gap is
 * cut there and each side read in turn (right first on a right-to-left page).
 *
 * A gap between aligned short items (a form, a key/value list, an unruled table) is a row structure,
 * not columns: it is not cut, so each row reads left to right.
 */
internal object MdOrder {

    fun order(items: List<MdItem>, rtl: Boolean): List<MdItem> {
        if (items.size <= 1) return items
        val sizes = items.mapNotNull { (it as? MdItem.Text)?.line?.sizePt }.sorted()
        val minGap = ((sizes.getOrNull(sizes.size / 2) ?: DEFAULT_SIZE) * MIN_GAP_EM).coerceAtLeast(MIN_GAP_PT)
        return keepTextRuns(items, Cutter(minGap, rtl).cut(items))
    }

    // A spanning title or figure can hide a gutter from XY-cut. Consecutive source lines
    // inside one column retain their order if the only interruptions come from beside them.
    private fun keepTextRuns(source: List<MdItem>, ordered: List<MdItem>): List<MdItem> {
        val positions = ordered.withIndex().associate { it.value to it.index }
        val runs = HashMap<MdItem, List<MdItem>>()
        var start = 0
        while (start < source.size) {
            val end = runEnd(source, start)
            if (end - start >= MIN_RUN_LINES) {
                val run = source.subList(start, end)
                if (interrupted(run, ordered, positions)) run.forEach { runs[it] = run }
            }
            start = end
        }
        if (runs.isEmpty()) return ordered
        return buildList {
            for (item in ordered) {
                val run = runs[item]
                when {
                    run == null -> add(item)
                    item === run.first() -> addAll(run)
                }
            }
        }
    }

    private fun runEnd(source: List<MdItem>, start: Int): Int {
        var end = start + 1
        val first = (source[start] as? MdItem.Text)?.line ?: return end
        if (first.rotated) return end
        var previous = first
        while (end < source.size && follows(first, previous, source[end])) {
            previous = (source[end] as MdItem.Text).line
            end++
        }
        return end
    }

    private fun follows(first: MdLine, previous: MdLine, item: MdItem): Boolean {
        val next = (item as? MdItem.Text)?.line ?: return false
        val pitch = (next.baseline - previous.baseline) / first.sizePt
        return !next.rotated && next.rtl == first.rtl && pitch in RUN_PITCH_EM &&
            abs(next.sizePt - first.sizePt) <= first.sizePt * RUN_SIZE_TOLERANCE &&
            abs(next.start - first.start) <= first.sizePt * RUN_INDENT_EM
    }

    private fun interrupted(run: List<MdItem>, ordered: List<MdItem>, positions: Map<MdItem, Int>): Boolean {
        val a = positions.getValue(run.first())
        val b = positions.getValue(run.last())
        if (b - a + 1 <= run.size) return false
        if (run.none { (it as MdItem.Text).line.text.count { c -> c == ' ' } + 1 >= PROSE_WORDS }) return false
        val left = run.minOf { it.left }
        val right = run.maxOf { it.right }
        val members = run.toSet()
        return run.all { positions.getValue(it) in a..b } &&
            ordered.subList(a, b + 1).all { it in members || it.right <= left || it.left >= right }
    }

    private class Cutter(val minGap: Float, val rtl: Boolean) {

        fun cut(items: List<MdItem>): List<MdItem> {
            if (items.size <= 1) return items
            val groups = ArrayList<MutableList<MdItem>>()
            for (band in bands(items)) {
                val last = groups.lastOrNull()
                if (last != null && verticalCut(last + band) != null) last += band else groups += band.toMutableList()
            }
            if (groups.size > 1) return groups.flatMap { cut(it) }
            val split = verticalCut(items) ?: return leaf(items)
            val (left, right) = items.partition { it.right <= split }
            return if (rtl) cut(right) + cut(left) else cut(left) + cut(right)
        }

        /** Items in runs that overlap from top to bottom, top first. */
        private fun bands(items: List<MdItem>): List<List<MdItem>> {
            val sorted = items.sortedBy { it.top }
            val bands = ArrayList<List<MdItem>>()
            var band = ArrayList<MdItem>()
            var bottom = Float.NEGATIVE_INFINITY
            for (item in sorted) {
                if (band.isNotEmpty() && item.top >= bottom) {
                    bands += band
                    band = ArrayList()
                }
                band += item
                bottom = if (band.size == 1) item.bottom else maxOf(bottom, item.bottom)
            }
            if (band.isNotEmpty()) bands += band
            return bands
        }

        /** The x of a column gap through [items] (items left of it end before it), or null. */
        fun verticalCut(items: List<MdItem>): Float? {
            if (items.size < 2) return null
            val sorted = items.sortedBy { it.left }
            val gaps = ArrayList<Pair<Float, Float>>()
            var reach = sorted.first().right
            for (item in sorted.drop(1)) {
                if (item.left - reach >= minGap) gaps += reach to item.left
                reach = maxOf(reach, item.right)
            }
            return gaps.sortedByDescending { it.second - it.first }.firstOrNull { (start, end) ->
                val (left, right) = items.partition { it.right <= start }
                left.isNotEmpty() && right.isNotEmpty() && end > start && sideBySide(
                    left,
                    right
                ) && !rowStructure(left, right)
            }?.first
        }

        /** Columns stand beside each other; a narrow table below an indented line is not a second column. */
        private fun sideBySide(left: List<MdItem>, right: List<MdItem>): Boolean {
            val top = maxOf(left.minOf { it.top }, right.minOf { it.top })
            val bottom = minOf(left.maxOf { it.bottom }, right.maxOf { it.bottom })
            val shorter = minOf(
                left.maxOf { it.bottom } - left.minOf { it.top },
                right.maxOf { it.bottom } - right.minOf { it.top }
            )
            return bottom - top >= shorter * SIDE_BY_SIDE
        }

        /**
         * Short items on both sides that share their baselines: rows of a form or an unruled table. Prose
         * columns fill most of their width, so two of them are cut even when their baselines align.
         */
        private fun rowStructure(left: List<MdItem>, right: List<MdItem>): Boolean {
            val leftLines = left.filterIsInstance<MdItem.Text>()
            val rightLines = right.filterIsInstance<MdItem.Text>()
            if (leftLines.isEmpty() || rightLines.isEmpty()) return false
            if (prose(leftLines) || prose(rightLines)) return false
            val aligned = leftLines.count { l ->
                rightLines.any { r -> abs(r.line.baseline - l.line.baseline) <= l.line.sizePt * SAME_ROW }
            }
            return aligned >= leftLines.size * ALIGNED_SHARE
        }

        /** Lines of running text: several words each, most filling the side's width (a form's fields are a word or two). */
        private fun prose(lines: List<MdItem.Text>): Boolean {
            val width = lines.maxOf { it.right } - lines.minOf { it.left }
            val widths = lines.map { it.width }.sorted()
            val words = lines.map { it.line.text.split(' ').size }.sorted()
            return words[words.size / 2] >= PROSE_WORDS && widths[widths.size / 2] >= width * PROSE_FILL
        }

        /** One column: top to bottom, items on one baseline in their direction's order. */
        private fun leaf(items: List<MdItem>): List<MdItem> {
            val sorted = items.sortedBy { it.row }
            val out = ArrayList<MdItem>(items.size)
            var i = 0
            while (i < sorted.size) {
                val first = sorted[i]
                val tolerance = ((first as? MdItem.Text)?.line?.sizePt ?: DEFAULT_SIZE) * SAME_ROW
                var j = i + 1
                while (j < sorted.size && sorted[j].row - first.row <= tolerance) j++
                val row = sorted.subList(i, j)
                val rtlRow = row.count { (it as? MdItem.Text)?.line?.rtl == true } * 2 > row.size
                val fromRight = rtlRow || rtl && row.none { it is MdItem.Text }
                out += if (fromRight) row.sortedByDescending { it.right } else row.sortedBy { it.left }
                i = j
            }
            return out
        }
    }

    private const val MIN_RUN_LINES = 3
    private val RUN_PITCH_EM = 0.65f..1.75f
    private const val RUN_INDENT_EM = 1.25f
    private const val RUN_SIZE_TOLERANCE = 0.25f
    private const val DEFAULT_SIZE = 10f
    private const val MIN_GAP_EM = 0.8f
    private const val MIN_GAP_PT = 4f
    private const val SAME_ROW = 0.35f
    private const val ALIGNED_SHARE = 0.6f
    private const val PROSE_WORDS = 4
    private const val PROSE_FILL = 0.6f
    private const val SIDE_BY_SIDE = 0.5f
}
