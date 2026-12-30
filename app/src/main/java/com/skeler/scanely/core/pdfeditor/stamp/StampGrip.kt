/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.stamp

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** The corners a stamp is held by, each with the side of its centre it is on. MOVE is the stamp itself. */
enum class StampGrip(internal val x: Int, internal val y: Int) {
    DELETE(-1, -1),
    ROTATE(1, -1),
    RESIZE(1, 1),
    MOVE(0, 0)
}

/** Where [grip] is on the page, [outPt] beyond the stamp's own corner. */
fun PdfEdit.Stamp.gripAt(grip: StampGrip, outPt: Float): Offset = box.center + Offset(
    grip.x * (box.width / 2 + outPt),
    grip.y * (box.height / 2 + outPt)
).turned(rotationDegrees)

/** The stamp's four corners, all the way round. */
fun PdfEdit.Stamp.corners(): List<Offset> = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (x, y) ->
    box.center + Offset(x * box.width / 2, y * box.height / 2).turned(rotationDegrees)
}

/** What a finger at [point] holds of this stamp, whose handles can be missed by [reachPt]; null beside it. */
fun PdfEdit.Stamp.gripUnder(point: Offset, outPt: Float, reachPt: Float): StampGrip? {
    // The stamp first: the handles stand outside it, and their reach would cover a small one whole.
    if (contains(point)) return StampGrip.MOVE
    fun missedBy(grip: StampGrip) = (gripAt(grip, outPt) - point).getDistance()
    return StampGrip.entries.filter { it != StampGrip.MOVE }.minBy(::missedBy).takeIf { missedBy(it) <= reachPt }
}

fun PdfEdit.Stamp.contains(point: Offset): Boolean = box.contains(uprightPoint(point))

/** [point] where it would be if the stamp stood upright, so that its [PdfEdit.Stamp.box] can be asked about it. */
fun PdfEdit.Stamp.uprightPoint(point: Offset): Offset = box.center + (point - box.center).turned(-rotationDegrees)

/** The stamp after its [grip] was dragged from [from] to [to], on a page [page] large. */
fun PdfEdit.Stamp.dragged(grip: StampGrip, from: Offset, to: Offset, page: Size): PdfEdit.Stamp = when (grip) {
    StampGrip.MOVE -> centredAt(box.center + to - from, page)
    StampGrip.RESIZE -> {
        val was = (from - box.center).getDistance()
        val share = if (was > 0f) (to - box.center).getDistance() / was else 1f
        scaled(share, page)
    }
    StampGrip.ROTATE -> {
        val turn = angleOf(to - box.center) - angleOf(from - box.center)
        copy(rotationDegrees = settled(rotationDegrees + turn))
    }
    StampGrip.DELETE -> this
}

/** At least some of the stamp stays on the page, or it could not be taken hold of again. */
private fun PdfEdit.Stamp.centredAt(point: Offset, page: Size): PdfEdit.Stamp {
    val centre = Offset(point.x.coerceIn(0f, page.width), point.y.coerceIn(0f, page.height))
    return copy(box = Rect(centre - Offset(box.width / 2, box.height / 2), box.size))
}

private fun PdfEdit.Stamp.scaled(share: Float, page: Size): PdfEdit.Stamp {
    val longest = max(box.width, box.height)
    val fitting = (longest * share).coerceIn(MIN_STAMP_PT, max(page.width, page.height)) / longest
    val size = box.size * fitting
    return copy(box = Rect(box.center - Offset(size.width / 2, size.height / 2), size))
}

private fun angleOf(arm: Offset): Float = Math.toDegrees(atan2(arm.y, arm.x).toDouble()).toFloat()

/** Within half a turn either way, and straight when it is nearly so. */
private fun settled(degrees: Float): Float {
    val within = ((degrees + HALF_TURN) % FULL_TURN + FULL_TURN) % FULL_TURN - HALF_TURN
    val straight = (within / EIGHTH_TURN).roundToInt() * EIGHTH_TURN
    return if (abs(within - straight) <= NEARLY_DEGREES) straight else within
}

private fun Offset.turned(degrees: Float): Offset {
    val angle = degrees * PI / HALF_TURN
    return Offset((x * cos(angle) - y * sin(angle)).toFloat(), (x * sin(angle) + y * cos(angle)).toFloat())
}

private const val HALF_TURN = 180f
private const val FULL_TURN = 360f
private const val EIGHTH_TURN = 45f
private const val NEARLY_DEGREES = 3f
private const val MIN_STAMP_PT = 28f
