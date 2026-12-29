/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** Which side a page is read from, told by where its labels stand, since no letter of a scan can be read. */
internal class PaperSide(private val page: PaperPage) {

    /** Whether the labels start on the right, as in Arabic; null when they don't tell. */
    fun isRightToLeft(fields: List<PaperField>): Boolean? {
        val lines = fields.filterNot { it.isSquare }
        val votes = lines.sumOf { field -> besideRow(field, lines) + above(field) }
        return if (votes == 0) null else votes > 0
    }

    /** A row starts with a label and ends with a field: 1 when it is the right end that has the label, -1 for the left. */
    private fun besideRow(field: PaperField, fields: List<PaperField>): Int {
        val heights = field.box.top..field.box.bottom + ROW_PT
        val row = fields.filter { it == field || it.footAt(field.box.center.x) in heights }
        // Once a row, by the field it starts with.
        if (row.any { it.box.left < field.box.left }) return 0
        val last = row.maxBy { it.box.right }
        val before = print(field, field.box.left - REACH_PT, field.box.left - EDGE_PT, BASE_PT).size
        val after = print(last, last.box.right + EDGE_PT, last.box.right + REACH_PT, BASE_PT).size
        val least = page.px(LETTERS_PT)
        return when {
            before >= least == after >= least -> 0
            after > before -> 1
            else -> -1
        }
    }

    /** The same for a label on top of [field], which starts at the side the page is read from. */
    private fun above(field: PaperField): Int {
        val (left, right) = field.box.left + EDGE_PT to field.box.right - EDGE_PT
        val label = print(field, left, right, field.box.height + EDGE_PT)
        if (label.size < page.px(LETTERS_PT)) return 0
        val lead = label.min() - left * page.scale
        val rest = right * page.scale - label.max()
        return when {
            abs(lead - rest) < (right - left) * page.scale * UNEVEN -> 0
            lead > rest -> 1
            else -> -1
        }
    }

    /**
     * Whether [field] has no label of its own: it starts right at the side of its cell, with nothing printed on top.
     * Then the row it is in says what it is for.
     */
    fun isBare(field: PaperField, isRightToLeft: Boolean): Boolean {
        val rise = page.px(BASE_PT)..page.px(BAND_PT)
        val edge = if (isRightToLeft) field.box.right else field.box.left
        val foot = (field.footAt(edge) * page.scale).toInt()
        val start = (edge * page.scale).toInt()
        page.lookAt(start.coerceIn(0, page.width - 1), foot.coerceIn(0, page.height - 1))
        val isAtSide = near(page.px(SIDE_PT)) { d ->
            rise.count { page.isInk(start + d, foot - it) } >= rise.count() * UPRIGHT_SHARE
        }
        val (left, right) = field.box.left + EDGE_PT to field.box.right - EDGE_PT
        val onTop = print(field, left, right, field.box.height + EDGE_PT).size
        // All along the field it is a line.
        return isAtSide && (onTop < page.px(LETTERS_PT) || onTop >= (right - left) * page.scale * LINE_SHARE)
    }

    /** The columns from [from] to [to] with print in them, in a band that starts [lift] above the foot of [field]. */
    private fun print(field: PaperField, from: Float, to: Float, lift: Float): List<Int> {
        val columns = max(0, (from * page.scale).toInt())..min(page.width - 1, (to * page.scale).toInt())
        val band = page.px(BAND_PT)
        return columns.filter { x ->
            val foot = ((field.footAt(x / page.scale) - lift) * page.scale).toInt()
            if ((x - columns.first) % page.px(TILE_PT) == 0) page.lookAt(x, foot.coerceIn(0, page.height - 1))
            // Ink all the way up is the side of a cell.
            (0 until band).count { page.isInk(x, foot - it) } in 1..(band * UPRIGHT_SHARE).toInt()
        }
    }

    private fun PaperField.footAt(x: Float) =
        box.bottom + (x - box.left) * tan(Math.toRadians(cells.first().tiltDegrees.toDouble())).toFloat()

    private companion object {
        const val REACH_PT = 200f
        const val EDGE_PT = 3f
        const val ROW_PT = 5f
        const val BASE_PT = 2f
        const val BAND_PT = 8f
        const val TILE_PT = 14f
        const val LETTERS_PT = 6f
        const val UNEVEN = 0.15f
        const val SIDE_PT = 3f
        const val LINE_SHARE = 0.9f
        const val UPRIGHT_SHARE = 0.9f
    }
}
