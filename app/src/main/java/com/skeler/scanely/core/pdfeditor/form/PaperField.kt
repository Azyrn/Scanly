/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** One answer a printed form asks for: a square to tick, a line of text, or one character in each of [cells]. */
data class PaperField(val cells: List<PaperSpot>) {
    constructor(spot: PaperSpot) : this(listOf(spot))

    val isSquare: Boolean get() = cells.size == 1 && cells.first().isSquare
    val isComb: Boolean get() = cells.size > 1

    /** Whether an answer in small print can take several lines. */
    val isTall: Boolean get() = !isComb && !isSquare && cells.first().isRoomFor(0f)
    val box: Rect
        get() = Rect(
            cells.minOf { it.box.left },
            cells.minOf { it.box.top },
            cells.maxOf { it.box.right },
            cells.maxOf { it.box.bottom }
        )

    fun contains(point: Offset): Boolean = cells.any { it.contains(point) }

    /** Whether [other] is this place too, seen a little differently: around a finger, or in a look at the whole page. */
    fun isSameAs(other: PaperField) = box.contains(other.box.center) && other.box.contains(box.center)
}

/** The field a finger at [point] only just missed. */
fun List<PaperField>.nearest(point: Offset): PaperField? {
    fun distanceTo(box: Rect) = Offset(
        maxOf(box.left - point.x, point.x - box.right, 0f),
        maxOf(box.top - point.y, point.y - box.bottom, 0f)
    ).getDistance()
    return minByOrNull { distanceTo(it.box) }?.takeIf { distanceTo(it.box) <= NEAR_PT }
}

/** The field around a finger at [point], all cells of it, though the page has not been looked over. */
fun PaperForm.fieldAt(point: Offset): PaperField? = spotAt(point)?.let { fieldOf(cellsAround(it, emptyList())) }

private fun fieldOf(cells: List<PaperSpot>) =
    PaperField(cells.map { if (it.isSquare || it.isCell) it else it.lowered() })

/**
 * What the page asks for, in the order it is meant to be filled in, with the cells of one number taken together.
 * [isRightToLeft] says how the page is read where that is known, which its own text tells better than its layout.
 */
fun PaperForm.sheet(isRightToLeft: Boolean? = null): PaperSheet {
    val found = spots()
    val leans = found.filterNot { it.isSquare }.map { it.tiltDegrees }.sorted()
    val lean = leans.getOrElse(leans.size / 2) { 0f }
    // What leans otherwise than the page is part of a drawing.
    val level = found.filter { it.isSquare || abs(it.tiltDegrees - lean) <= LEAN_DEGREES }
    val runs = mutableListOf<List<PaperSpot>>()
    level.sortedBy { it.box.left }.forEach { spot ->
        if (runs.none { run -> run.any { it.contains(spot.box.center) } }) runs += cellsAround(spot, found)
    }
    return sheetOf(
        runs
            // Alone, a strip taller than wide is the space beside something.
            .filterNot {
                it.size == 1 && !it[0].isSquare && it[0].box.width < min(MIN_WIDTH_PT, it[0].box.height * STRIP)
            }
            .map(::fieldOf),
        isRightToLeft
    )
}

/** A line on open paper wants one line of text, however much is empty above it. */
private fun PaperSpot.lowered() = copy(box = box.copy(top = max(box.top, box.bottom - LINE_ROOM_PT)))

/** [spot] with the cells of the same number on both sides of it, which can be too faint to have been [found]. */
private fun PaperForm.cellsAround(spot: PaperSpot, found: List<PaperSpot>): List<PaperSpot> {
    fun beside(cell: PaperSpot, side: Int): PaperSpot? {
        val step = cell.box.width * NEXT_CELL
        val rise = step * side * tan(Math.toRadians(cell.tiltDegrees.toDouble())).toFloat()
        val point = cell.box.center + Offset(step * side, rise)
        val next = found.firstOrNull { it.contains(point) } ?: spotAt(point)
        return next?.takeIf { if (side > 0) cell.isFollowedBy(it) else it.isFollowedBy(cell) }
    }
    val before = generateSequence(beside(spot, -1)) { beside(it, -1) }.take(MAX_CELLS).toList()
    val after = generateSequence(beside(spot, 1)) { beside(it, 1) }.take(MAX_CELLS).toList()
    val cells = before.reversed() + spot + after
    // On a crooked scan some cells look a little wider than others.
    val isNumber = cells.count { it.isNarrow } * 2 > cells.size ||
        cells.size >= LEAST_WIDE_CELLS && cells.count(::standsAlone) * 2 > cells.size
    if (isNumber || !spot.isNarrow) return if (isNumber) cells else listOf(spot)
    return before.takeWhile { it.isNarrow }.reversed() + spot + after.takeWhile { it.isNarrow }
}

/** As narrow as the cell for one character usually is; a wider one can as well be the cell of a table. */
private val PaperSpot.isNarrow get() = box.width <= min(MAX_CELL_PT, box.height * WIDEST_CELL)

/** Whether [next] is the cell for the character after this one's: beside it, and the same size. */
private fun PaperSpot.isFollowedBy(next: PaperSpot): Boolean {
    val gap = next.box.left - box.right
    val isSmall = max(box.width, next.box.width) <= min(MAX_WIDE_CELL_PT, box.height * WIDEST_STRIP_CELL)
    // Squares to tick can stand close together too, but those are small.
    val isBeside = gap in -1f..(if (box.width >= DIGIT_SQUARE_PT) box.width * CELL_GAP else WALL_PT)
    return isSmall && isBeside && (isSquare || isCell) &&
        abs(next.box.width - box.width) <= box.width * CELL_UNEVEN &&
        abs(next.box.height - box.height) <= box.height * CELL_UNEVEN &&
        abs(next.box.bottom - box.bottom) <= box.height * CELL_UNEVEN
}

private const val LEAN_DEGREES = 1.5f
private const val MIN_WIDTH_PT = 24f
private const val STRIP = 1.3f
private const val NEAR_PT = 10f
private const val LINE_ROOM_PT = 18f
private const val MAX_CELL_PT = 30f
private const val WIDEST_CELL = 1.4f
private const val MAX_WIDE_CELL_PT = 45f
private const val WIDEST_STRIP_CELL = 2.4f
private const val LEAST_WIDE_CELLS = 5
private const val DIGIT_SQUARE_PT = 11f
private const val NEXT_CELL = 1.2f
private const val MAX_CELLS = 40
private const val CELL_GAP = 0.45f
private const val WALL_PT = 2.5f
private const val CELL_UNEVEN = 0.25f
