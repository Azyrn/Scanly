/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawTransform
import kotlin.math.max
import kotlin.math.min

/**
 * Maps between the page's own coordinate system and the canvas.
 *
 * Every marking is stored in page points on the upright page, because that is the space the
 * overlay is stamped in. Rotation and zoom therefore live here and nowhere else: the drawing code
 * and the gesture code both work in page points and never learn that the page is turned.
 */
data class PageProjection(
    val containerSize: Size,
    val pageWidthPt: Float,
    val pageHeightPt: Float,
    val rotation: Int = 0,
    val zoom: Float = 1f,
    val pan: Offset = Offset.Zero,
    /** How much of the container's bottom the typing panel and the keyboard hide. */
    val covered: Float = 0f,
    /** How much higher the container's top is than usual, while the bar above the page makes room for it. */
    val raise: Float = 0f
) {
    private val quarterTurns: Int = ((rotation / 90) % 4 + 4) % 4

    private val displayWidthPt: Float
        get() = if (quarterTurns % 2 == 0) pageWidthPt else pageHeightPt

    private val displayHeightPt: Float
        get() = if (quarterTurns % 2 == 0) pageHeightPt else pageWidthPt

    val fitScale: Float
        get() = min(
            containerSize.width / displayWidthPt.coerceAtLeast(1f),
            containerSize.height / displayHeightPt.coerceAtLeast(1f)
        )

    val scale: Float get() = fitScale * zoom

    private val centre: Offset
        get() = Offset(containerSize.width / 2f, containerSize.height / 2f) + pan

    /** Canvas pixels to page points. */
    fun toPage(offset: Offset): Offset {
        val local = (offset - centre) / scale.coerceAtLeast(0.0001f)
        val unrotated = when (quarterTurns) {
            1 -> Offset(local.y, -local.x)
            2 -> Offset(-local.x, -local.y)
            3 -> Offset(-local.y, local.x)
            else -> local
        }
        return Offset(unrotated.x + pageWidthPt / 2f, unrotated.y + pageHeightPt / 2f)
    }

    /** How far the page pans each way before an edge comes in: half of what it overflows the container by. */
    fun panLimit(): Offset = Offset(
        ((displayWidthPt * scale - containerSize.width) / 2f).coerceAtLeast(0f),
        ((displayHeightPt * scale - containerSize.height) / 2f).coerceAtLeast(0f)
    )

    /** The same view of the page in a container without its [raise]. */
    fun lowered(): PageProjection = resized(-raise).copy(raise = 0f)

    /** The same view of the page in a container [by] px higher at its top. */
    fun raised(by: Float): PageProjection = resized(by).copy(raise = by)

    private fun resized(more: Float): PageProjection {
        val other = copy(containerSize = Size(containerSize.width, containerSize.height + more))
        // The page scales with its container and stays centred in it; undone, every point keeps its place on the screen.
        return other.copy(zoom = zoom * fitScale / other.fitScale, pan = pan + Offset(0f, more / 2))
    }

    /** Where the pan may rest: within [panLimit], and further up by whatever is [covered] so the page's foot can be seen. */
    fun panRange(): Rect {
        val limit = panLimit()
        return Rect(-limit.x, -limit.y - covered, limit.x, limit.y)
    }

    /** The same view with the page back within its [panRange]. */
    fun settled(): PageProjection {
        val range = panRange()
        return copy(pan = Offset(pan.x.coerceIn(range.left, range.right), pan.y.coerceIn(range.top, range.bottom)))
    }

    /**
     * The nearest view to this one in which [box] can be typed into. It moves the page only as far as it takes to
     * show the box, and keeps a zoom that already reads well, so going from field to field is a short glide. A box
     * wider than the screen shows the end its text starts from, rather than zooming out and in again for one line.
     *
     * [largest] is the zoom it never goes beyond by itself: on a wide screen the page would become huge.
     */
    fun closeUpOn(box: Rect, isRightToLeft: Boolean = false, largest: Float = Float.MAX_VALUE): PageProjection {
        val reading = min(containerSize.width / (READING_WIDTH_PT * fitScale), largest).coerceAtLeast(1f)
        val near = copy(zoom = if (zoom >= reading * KEPT_ZOOM) zoom else reading)
        // The box grows where it is, so the page does not swing sideways while it zooms.
        val grown = near.copy(pan = pan + toCanvas(box).center - near.toCanvas(box).center)
        val place = grown.toCanvas(box)
        val margin = containerSize.width * SIDE_MARGIN
        val visible = containerSize.height - covered
        val shift = Offset(
            shiftInto(place.left, place.right, margin, containerSize.width - margin, isEndFirst = isRightToLeft),
            shiftInto(place.top, place.bottom, visible * BAND_TOP, visible * BAND_BOTTOM)
        )
        return grown.copy(pan = grown.pan + shift).settled()
    }

    /** Page points to canvas pixels, for a whole box. */
    private fun toCanvas(box: Rect): Rect {
        val a = toCanvas(box.topLeft)
        val b = toCanvas(box.bottomRight)
        return Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    /** Page points to canvas pixels. */
    fun toCanvas(point: Offset): Offset {
        val local = Offset(point.x - pageWidthPt / 2f, point.y - pageHeightPt / 2f)
        val turned = when (quarterTurns) {
            1 -> Offset(-local.y, local.x)
            2 -> Offset(-local.x, -local.y)
            3 -> Offset(local.y, -local.x)
            else -> local
        }
        return centre + turned * scale
    }

    fun clampToPage(point: Offset): Offset = Offset(
        point.x.coerceIn(0f, pageWidthPt),
        point.y.coerceIn(0f, pageHeightPt)
    )

    /** Applies the page transform, after which the draw block works in page points. */
    fun DrawTransform.applyPageTransform() {
        translate(centre.x, centre.y)
        rotate(quarterTurns * QUARTER_TURN_DEGREES, Offset.Zero)
        scale(scale, scale, Offset.Zero)
        translate(-pageWidthPt / 2f, -pageHeightPt / 2f)
    }
}

private const val QUARTER_TURN_DEGREES = 90f

/** The smallest move that brings [start]..[end] into [min]..[max]; what is too long for it shows its start, or its end. */
private fun shiftInto(start: Float, end: Float, min: Float, max: Float, isEndFirst: Boolean = false): Float {
    val isTooLong = end - start > max - min
    return when {
        isTooLong && isEndFirst -> max - end
        isTooLong || start < min -> min - start
        end > max -> max - end
        else -> 0f
    }
}

/** What a field keeps free on each side, as part of the screen's width. */
private const val SIDE_MARGIN = 0.04f

/** A close-up shows this much of the page across the screen: small print is readable and the label stays in sight. */
private const val READING_WIDTH_PT = 380f

/** A zoom down to this much of the reading one is left alone. */
private const val KEPT_ZOOM = 0.7f

/** The part of the visible height a field may rest in: its label above it, the next fields below. */
private const val BAND_TOP = 0.2f
private const val BAND_BOTTOM = 0.7f
