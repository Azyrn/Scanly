/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** An upright printed line with something different on each side, between two lines that cross it. */
data class PaperDivider(val top: Offset, val bottom: Offset)

/** What was found on one page of a form that is only paper. */
data class PaperSheet(
    val fields: List<PaperField> = emptyList(),
    val dividers: List<PaperDivider> = emptyList(),
    /** Whether the labels stand on the right of their fields; null when the page doesn't tell. */
    val isRightToLeft: Boolean? = null,
    /** The fields without a label of their own, which are part of the row beside them. */
    val bare: Set<PaperField> = emptySet()
) {
    /**
     * [fields] in the order the form is meant to be filled in: row by row, but one side of a divider before the
     * other. Without a divider only rows that can't belong together make two columns.
     */
    fun inReadingOrder(fields: List<PaperField>): List<PaperField> {
        val leans = fields.filterNot { it.isSquare }.map { it.cells.first().tiltDegrees }.sorted()
        val lean = tan(Math.toRadians(leans.getOrElse(leans.size / 2) { 0f }.toDouble())).toFloat()
        val lines = dividers.map { it.levelled(lean) }
        return ordered(fields.map { Place(it, lean) }, lines).map { it.field }
    }

    private fun ordered(places: List<Place>, dividers: List<Line>): List<Place> {
        if (places.size < 2) return places
        val split = dividers.filter { it.isBetween(places) }.maxByOrNull { it.bottom - it.top }
            ?: gutterOf(places)
            ?: return rowsOf(places).flatten()
        val (beside, rest) = places.partition { it.middle in split.top..split.bottom }
        val (left, right) = beside.partition { it.center < split.x }
        val sides = if (isRightToLeft == true) listOf(right, left) else listOf(left, right)
        return ordered(rest.filter { it.middle < split.top }, dividers) +
            sides.flatMap { ordered(it, dividers) } +
            ordered(rest.filter { it.middle > split.bottom }, dividers)
    }

    /** Top to bottom, and from the side the page is read from within a row; what stands level shares a row. */
    private fun rowsOf(places: List<Place>): List<List<Place>> {
        val rows = mutableListOf<MutableList<Place>>()
        places.sortedBy { it.foot }.forEach { place ->
            val row = rows.lastOrNull()?.takeIf { place.foot - it.first().foot <= ROW_PT }
            if (row != null) row += place else rows += mutableListOf(place)
        }
        return rows.map { row -> row.sortedBy { if (isRightToLeft == true) -it.right else it.left } }
    }

    /** The open strip between two columns that no line divides, or null. */
    private fun gutterOf(places: List<Place>): Line? = places.map { it.left }.distinct()
        .flatMap { x -> besideGutter(places, x - 1f) }
        .maxByOrNull { (_, count) -> count }?.first

    /** The parts of an upright line at [x] with a column on each side, and how many fields those have. */
    private fun besideGutter(places: List<Place>, x: Float): List<Pair<Line, Int>> {
        val runs = mutableListOf(mutableListOf<Place>())
        places.sortedBy { it.foot }.forEach { place ->
            if (place.left < x && place.right > x) runs += mutableListOf<Place>() else runs.last() += place
        }
        return runs.filter { run ->
            val (left, right) = run.filterNot { it.field.isSquare }.partition { it.right <= x }
            val far = rowsOf(if (isRightToLeft == true) left else right).map { it.first() }
            far.count { it.field in bare } * 2 <= far.size && areColumns(left, right)
        }.map { run -> Line(x, run.minOf { it.middle }, run.maxOf { it.middle }) to run.size }
    }

    /**
     * Whether the two sides have rows of their own. Rows that are level say nothing, and one a whole line below
     * another may follow it; but no two rows of the same column are half a line apart.
     */
    private fun areColumns(left: List<Place>, right: List<Place>): Boolean {
        val (some, others) = listOf(left, right)
            .map { side -> rowsOf(side).map { it.first().foot } }
            .sortedBy { it.size }
        if (some.size < 2) return false
        val offsets = some.map { foot -> others.minOf { abs(it - foot) } }
        return offsets.count { it > ROW_PT && it < HALF_LINE_PT } >= max(2, offsets.count { it <= ROW_PT })
    }

    /** A field as it would stand on a page that is level. */
    private class Place(val field: PaperField, lean: Float) {
        private val box = field.box
        private val corner = box.bottomLeft.levelled(lean)
        val foot = corner.y
        val left = corner.x
        val right = left + box.width
        val center = left + box.width / 2
        val middle = foot - min(box.height, LINE_PT) / 2
    }

    private class Line(val x: Float, val top: Float, val bottom: Float) {
        fun isBetween(places: List<Place>): Boolean {
            val beside = places.filter { it.middle in top..bottom }
            return beside.any { it.center < x } && beside.any { it.center > x }
        }
    }

    private fun PaperDivider.levelled(lean: Float): Line {
        val (from, to) = top.levelled(lean) to bottom.levelled(lean)
        return Line((from.x + to.x) / 2, from.y, to.y)
    }

    private companion object {
        const val ROW_PT = 5f
        const val HALF_LINE_PT = 14f
        const val LINE_PT = 18f

        fun Offset.levelled(lean: Float) = Offset(x + y * lean, y - x * lean)
    }
}
