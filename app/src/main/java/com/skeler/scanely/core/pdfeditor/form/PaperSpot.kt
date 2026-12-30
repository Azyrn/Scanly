/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/** An empty place on a printed form: a small square to tick, or room to write on a line or in a frame. */
data class PaperSpot(
    val box: Rect,
    val isSquare: Boolean,
    /** The room is a cell with a side, not just a line to write on. */
    val isCell: Boolean = false,
    /** How far the printed line leans, clockwise; the box's bottom is its height at the box's left. */
    val tiltDegrees: Float = 0f,
    /** How far above the line the print right before the room stands, such as a "$"; null without any. */
    val printLiftPt: Float? = null
) {
    /** Whether [point] is in the room, which leans as its line does. */
    fun contains(point: Offset): Boolean {
        val climb = (point.x - box.left) * tan(Math.toRadians(tiltDegrees.toDouble())).toFloat()
        return box.contains(Offset(point.x, point.y - climb))
    }

    /** The size and baseline for a line of print here, no larger than [largestPt]. */
    fun lineOf(largestPt: Float): PaperLine {
        // Half points, so that the cells of one form, never quite equal on a scan, get one size.
        return lineAt(min(largestPt, max(MIN_TEXT_PT, floor(box.height * TEXT_SHARE * 2) / 2)))
    }

    /** The baseline for print of exactly [size]. */
    fun lineAt(size: Float): PaperLine {
        val onLine = size * LINE_GAP
        // Level with the print it continues; else in the middle of a cell, as a form filled on a computer
        // has it, or just above a line.
        val gap = printLiftPt ?: if (isCell) max(onLine, (box.height - size * CAPITALS) / 2) else onLine
        return PaperLine(size, box.bottom - min(gap, size * MAX_GAP))
    }

    /** Whether an answer of [size] can go on in a second line here, as an address does. */
    fun isRoomFor(size: Float): Boolean = isCell && box.height >= max(ROOMY_PT, size * TWO_LINES)

    private companion object {
        const val ROOMY_PT = 30f
        const val TWO_LINES = 2.5f
        const val MIN_TEXT_PT = 4f
        const val TEXT_SHARE = 0.75f
        const val LINE_GAP = 0.25f
        const val MAX_GAP = 0.5f

        /** The height of a capital letter, as a share of the text size. */
        const val CAPITALS = 0.72f
    }
}

data class PaperLine(val sizePt: Float, val baselinePt: Float)
