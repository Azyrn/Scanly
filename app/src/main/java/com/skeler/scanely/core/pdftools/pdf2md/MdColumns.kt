/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

/**
 * Columns of a table drawn without vertical rules, chosen for the whole table at once instead of strip by strip.
 *
 * [cuts]: the column edges. As Tabula's and camelot's stream mode (after Nurminen's text-alignment rule), a cut is
 * supported by the rows it separates cleanly, with words on both sides and none across it; following Hu et al.'s
 * optimal-partition table detection, the set of cuts is the one that maximises the total support less a cost per
 * column, every column holding words in a share of the rows. Only body rows (two word groups or more) vote, so a
 * full-width title or a header over several columns cannot veto a cut.
 *
 * [MdAlignment.align]: a row's runs of words placed on those columns in order, by the same kind of dynamic programme as sequence
 * alignment: a run pays for its width outside its columns and for every column it covers without reaching across
 * the cut between them, so empty cells stay empty in the right column and a header over several columns becomes one
 * cell spanning them.
 */
internal object MdColumns {

    /** x-intervals of a row's words, left to right. */
    class Words(val spans: List<Pair<Float, Float>>)

    fun cuts(rows: List<Words>, size: Float): List<Float> {
        if (rows.size < MIN_ROWS) return emptyList()
        val body = body(rows, size)
        val strips = strips(body, size * MIN_STRIP_EM)
        return if (strips.isEmpty()) emptyList() else choose(body, strips)
    }

    /** The rows without their headings: a row reaching across a strip most other rows keep clear spans columns. */
    fun body(rows: List<Words>, size: Float): List<Words> {
        val strong = strips(rows, size * MIN_STRIP_EM).filter { strip ->
            rows.count { clean(it, strip) } >= rows.size * STRONG_SHARE
        }
        val headers = rows.filter { row -> strong.any { crosses(row, it) } }.toSet()
        return if (rows.size - headers.size >= MIN_ROWS) rows - headers else rows
    }

    /** The dynamic programme over [strips], left to right: the best set of cuts, as their middles. */
    private fun choose(body: List<Words>, strips: List<Pair<Float, Float>>): List<Float> {
        val mids = strips.map { (a, b) -> (a + b) / 2 }
        val minFill = body.size * MIN_FILL_SHARE
        // best[j]: the best total with the last cut at strip j; from[j]: the cut before it, or -1 for none.
        val best = FloatArray(strips.size) { Float.NEGATIVE_INFINITY }
        val from = IntArray(strips.size) { -1 }
        for (j in strips.indices) {
            val own = gain(body, strips[j]) - body.size * COLUMN_COST_SHARE
            if (filled(body, Float.NEGATIVE_INFINITY, mids[j]) >= minFill) best[j] = own
            for (i in 0 until j) {
                val reachable = best[i] > Float.NEGATIVE_INFINITY && filled(body, mids[i], mids[j]) >= minFill
                if (reachable && best[i] + own > best[j]) {
                    best[j] = best[i] + own
                    from[j] = i
                }
            }
        }
        var last = strips.indices.filter { filled(body, mids[it], Float.POSITIVE_INFINITY) >= minFill }
            .maxByOrNull { best[it] }?.takeIf { best[it] > 0f } ?: -1
        val chosen = ArrayList<Float>()
        while (last >= 0) {
            chosen += mids[last]
            last = from[last]
        }
        return chosen.sorted()
    }

    /** Whitespace strips between word edges at least [MIN_STRIP_EM] wide: the candidate cuts. */
    private fun strips(body: List<Words>, width: Float): List<Pair<Float, Float>> {
        val edges = body.flatMap { row -> row.spans.flatMap { listOf(it.first, it.second) } }.distinct().sorted()
        return edges.zipWithNext().filter { (a, b) -> b - a >= width }
    }

    /** Rows the strip separates cleanly, less [CROSSING_WEIGHT] for every row it would cut a word of. */
    private fun gain(body: List<Words>, strip: Pair<Float, Float>): Float {
        var clean = 0
        var crossing = 0
        for (row in body) {
            when {
                crosses(row, strip) -> crossing++
                clean(row, strip) -> clean++
            }
        }
        return clean - CROSSING_WEIGHT * crossing
    }

    private fun crosses(row: Words, strip: Pair<Float, Float>): Boolean =
        row.spans.any { it.first < strip.second && it.second > strip.first }

    private fun clean(row: Words, strip: Pair<Float, Float>): Boolean = !crosses(row, strip) &&
        row.spans.any { it.second <= strip.first } && row.spans.any { it.first >= strip.second }

    private fun filled(body: List<Words>, from: Float, to: Float): Int =
        body.count { row -> row.spans.any { (it.first + it.second) / 2 in from..to } }

    private const val MIN_ROWS = 3
    private const val MIN_STRIP_EM = 0.8f
    private const val CROSSING_WEIGHT = 2f
    private const val COLUMN_COST_SHARE = 0.5f
    private const val MIN_FILL_SHARE = 0.3f
    private const val STRONG_SHARE = 0.6f
}

/** A row's runs of words placed on a table's columns: see [MdColumns]. */
internal object MdAlignment {

    /**
     * [runs] (a row's word groups, left to right) placed on the columns between [edges]: for each run the first and
     * last column it occupies. Runs that no edge separates are one cell's text and must be joined by the caller first.
     */
    fun align(runs: List<Pair<Float, Float>>, edges: List<Float>, size: Float): List<IntRange> {
        val columns = edges.size - 1
        if (runs.isEmpty()) return emptyList()
        if (runs.size > columns) return runs.indices.map { minOf(it, columns - 1)..minOf(it, columns - 1) }
        // cost[t][k]: runs 0..t placed, run t ending at column k; start[t][k]: the column run t then starts at.
        val cost = Array(runs.size) { FloatArray(columns) { Float.POSITIVE_INFINITY } }
        val start = Array(runs.size) { IntArray(columns) }
        for (t in runs.indices) {
            for (k in 0 until columns) {
                for (j in 0..k) {
                    val before = if (t == 0) 0f else cheapest(cost[t - 1], j)
                    val total = before + place(runs[t], j, k, edges, size)
                    if (total < cost[t][k]) {
                        cost[t][k] = total
                        start[t][k] = j
                    }
                }
            }
        }
        return backtrack(cost, start, columns)
    }

    private fun backtrack(cost: Array<FloatArray>, start: Array<IntArray>, columns: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        var k = (0 until columns).minBy { cost[cost.lastIndex][it] }
        for (t in cost.indices.reversed()) {
            val j = start[t][k]
            out += j..k
            if (t > 0) k = (0 until j).minBy { cost[t - 1][it] }
        }
        return out.reversed()
    }

    /** The least cost of the previous runs ending before column [before]. */
    private fun cheapest(previous: FloatArray, before: Int): Float =
        (0 until before).minOfOrNull { previous[it] } ?: Float.POSITIVE_INFINITY

    /** What placing [run] on columns [first]..[last] costs, in ems. */
    private fun place(run: Pair<Float, Float>, first: Int, last: Int, edges: List<Float>, size: Float): Float {
        val (a, b) = run
        val outside = maxOf(0f, edges[first] - a) + maxOf(0f, b - edges[last + 1])
        val unreached = (first + 1..last).count { c -> edges[c] <= a || edges[c] >= b }
        return outside / size + unreached * SPAN_COST
    }

    private const val SPAN_COST = 4f
}
