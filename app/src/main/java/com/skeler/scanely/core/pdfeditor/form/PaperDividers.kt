/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset

/**
 * The upright lines that keep two parts of a page apart, cut wherever a line crosses them: what is level across a cut
 * is a row of a table. [bare] are the [fields] without a label of their own, which are part of the row beside them.
 */
internal class PaperDividers(
    private val page: PaperPage,
    private val fields: List<PaperField>,
    private val bare: Set<PaperField>,
    private val isRightToLeft: Boolean
) {

    fun find(): List<PaperDivider> {
        val found = mutableListOf<Upright>()
        val tile = page.px(TILE_PT)
        for (y in tile / 2 until page.height step page.px(SEED_STEP_PT)) {
            for (x in 1 until page.width) {
                if (x % tile == 1) page.lookAt(x, y)
                val isEdge = page.isInk(x, y) && !page.isInk(x - 1, y)
                if (isEdge && found.none { it.isAt(x, y, page.px(SAME_PT)) }) uprightAt(x, y)?.let { found += it }
            }
        }
        val kept = found.filter(::isDivider)
        return kept.flatMap { cut(it, kept) }
    }

    /** Whether there are fields on both sides, and the first ones on the far side have labels of their own. */
    private fun isDivider(line: Upright): Boolean {
        val beside = fields.filter(line::isBeside)
        val (left, right) = beside.partition { it.box.center.x < line.xAt(it.box.center.y) }
        val far = if (isRightToLeft) left.sortedByDescending { it.box.right } else right.sortedBy { it.box.left }
        val first = far.filterIndexed { i, field ->
            far.take(i).none { field.box.center.y in it.box.top..it.box.bottom }
        }
        return left.isNotEmpty() && right.isNotEmpty() && first.count { it in bare } * 2 <= first.size
    }

    private fun uprightAt(x: Int, y: Int): Upright? {
        val above = follow(x, y, -1)
        val below = follow(x, y, 1)
        val line = Upright(y - above.size, above.reversed() + x + below)
        val rows = line.columns.size
        if (rows < page.px(MIN_LENGTH_PT)) return null
        // A bar or a picture is as long, but not as thin.
        val thickest = page.px(THICKEST_PT)
        val wide = line.columns.withIndex().count { (i, column) -> page.isInk(column + thickest, line.top + i) }
        return line.takeIf { wide < rows * WIDE_SHARE }
    }

    private fun follow(x: Int, y: Int, step: Int): List<Int> {
        val columns = mutableListOf<Int>()
        val widestGap = page.px(GAP_PT)
        var column = x
        var length = 0
        var row = y + step
        while (row in 0 until page.height && columns.size - length <= widestGap) {
            val lean = LEAN.firstOrNull { page.isInk(column + it, row) }
            if (lean != null) column += lean
            columns += column
            if (lean != null) length = columns.size
            row += step
        }
        return columns.take(length)
    }

    private fun cut(line: Upright, others: List<Upright>): List<PaperDivider> {
        val last = line.columns.size - 1
        page.lookAt(line.columns[last / 2], line.top + last / 2)
        val cuts = (0..last).filter {
            isCrossed(line.columns[it], line.top + it) && isAcross(line.columns[it], line.top + it, others - line)
        }
        return (listOf(0) + cuts + last).zipWithNext()
            .filter { (from, to) -> to - from >= page.px(MIN_PIECE_PT) }
            .map { (from, to) -> PaperDivider(line.pointAt(from), line.pointAt(to)) }
    }

    /** Whether a level line runs on both sides of the upright one. */
    private fun isCrossed(x: Int, y: Int): Boolean {
        val reach = page.px(THICKEST_PT)..page.px(CROSS_PT)
        return listOf(-1, 1).all { side ->
            reach.count { d -> near(1) { page.isInk(x + d * side, y + it) } } >= reach.count() * CROSS_SHARE
        }
    }

    /** Whether the line crossing at ([x], [y]) runs past every field around, up to the next divider on each side. */
    private fun isAcross(x: Int, y: Int, others: List<Upright>): Boolean {
        val rule = page.ruleAt(x + page.px(THICKEST_PT) + 1, y) ?: return true
        val (at, row) = x / page.scale to y / page.scale
        val walls = others.mapNotNull { it.columns.getOrNull(y - it.top) }.map { it / page.scale }
        val from = walls.filter { it < at }.maxOrNull() ?: 0f
        val to = walls.filter { it > at }.minOrNull() ?: (page.width / page.scale)
        val near = fields.map { it.box }.filter {
            it.center.x in from..to && it.top - NEAR_PT < row && it.bottom + NEAR_PT > row
        }
        val (start, end) = rule.first / page.scale - SLACK_PT to rule.last / page.scale + SLACK_PT
        return near.all { it.left >= start && it.right <= end }
    }

    private inner class Upright(val top: Int, val columns: List<Int>) {
        fun isAt(x: Int, y: Int, slack: Int) =
            columns.getOrNull(y - top)?.let { it in x - slack..x + slack } == true

        fun xAt(y: Float) = columns[((y * page.scale).toInt() - top).coerceIn(columns.indices)] / page.scale

        fun isBeside(field: PaperField) = (field.box.center.y * page.scale).toInt() - top in columns.indices

        fun pointAt(index: Int) = Offset(columns[index] / page.scale, (top + index) / page.scale)
    }

    private companion object {
        /** Straight on first, then a pixel to either side. */
        val LEAN = intArrayOf(0, 1, -1)
        const val TILE_PT = 14f
        const val SEED_STEP_PT = 10f
        const val SAME_PT = 3f
        const val MIN_LENGTH_PT = 24f
        const val MIN_PIECE_PT = 12f
        const val THICKEST_PT = 3f
        const val WIDE_SHARE = 0.3f
        const val GAP_PT = 1f
        const val NEAR_PT = 24f
        const val SLACK_PT = 8f
        const val CROSS_PT = 12f
        const val CROSS_SHARE = 0.85f
    }
}
