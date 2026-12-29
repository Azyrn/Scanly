/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.skeler.scanely.ui.theme.GestureDefaults
import com.skeler.scanely.ui.theme.RubberBand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Zoom and pan of one page in the editor, driven by two fingers, or by one while a form is filled in.
 *
 * While the fingers are down the page is the fingers: the point under the pinch stays under it, and
 * past 1×–[maxZoom] or past the page's edges the page rubber-bands instead of stopping. When they lift,
 * zoom springs back into range and pan carries on with the fingers' speed (Android's fling curve), its
 * end clamped to the page, finishing on a spring. A new pinch catches both where they are.
 *
 * Zoom and pan are animation state: read [projection] in a draw or pointer lambda, never in composition,
 * so a pinch frame redraws the page without recomposing it.
 */
@Stable
class PageViewport(
    private val scope: CoroutineScope,
    private val decay: DecayAnimationSpec<Float>,
    private val maxZoom: Float
) {
    // Kept for the page area without its raise, so the page stays where it is, moving or not, when that comes or goes.
    private val zoomState = Animatable(1f)
    private val panState = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    private val tracker = VelocityTracker()
    private var rawZoom = 1f
    private var rawPan = Offset.Zero

    /** [base] with the current zoom and pan applied. */
    fun projection(base: PageProjection): PageProjection =
        base.lowered().copy(zoom = zoomState.value, pan = panState.value).raised(base.raise)

    /** Two fingers are down: stop any settle and resume from where the page shows now. */
    fun start(base: PageProjection) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            zoomState.stop()
            panState.stop()
        }
        val shown = projection(base)
        val (zoom, pan) = shown.zoom to shown.pan
        rawZoom = RubberBand.unbanded(zoom, 1f, maxZoom, GestureDefaults.ZOOM_BAND)
        val range = base.copy(zoom = zoom).panRange()
        rawPan = Offset(
            RubberBand.unbanded(pan.x, range.left, range.right, base.containerSize.width),
            RubberBand.unbanded(pan.y, range.top, range.bottom, base.containerSize.height)
        )
        tracker.resetTracking()
    }

    /** One pointer event of the pinch: [centroid] in canvas px, [panChange] in px, [zoomChange] a ratio. */
    fun transform(base: PageProjection, centroid: Offset, panChange: Offset, zoomChange: Float, timeMillis: Long) {
        tracker.addPosition(timeMillis, centroid)
        val shown = projection(base)
        val (before, pan) = shown.zoom to shown.pan
        rawZoom *= zoomChange
        val shownZoom = RubberBand.banded(rawZoom, 1f, maxZoom, GestureDefaults.ZOOM_BAND)
        // Zoom about the fingers: the page point under the centroid moves with it, as the finger would.
        val anchor = centroid - base.containerSize.center - pan
        rawPan += anchor * (1f - shownZoom / before) + panChange
        val shownPan = banded(base, shownZoom, rawPan)
        val kept = base.copy(zoom = shownZoom, pan = shownPan).lowered()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            zoomState.snapTo(kept.zoom)
            panState.snapTo(kept.pan)
        }
    }

    /** The fingers lifted: settle into range from their speed. */
    fun release(base: PageProjection, reducedMotion: Boolean) {
        val velocity = tracker.calculateVelocity().let { Offset(it.x, it.y) }
        val start = if (reducedMotion) Offset.Zero else velocity
        val shown = projection(base)
        val (zoom, pan) = shown.zoom to shown.pan
        val targetZoom = zoom.coerceIn(1f, maxZoom)
        val projected = Offset(decay.calculateTargetValue(pan.x, start.x), decay.calculateTargetValue(pan.y, start.y))
        val targetPan = base.copy(zoom = targetZoom, pan = projected).settled().pan
        val kept = base.copy(zoom = targetZoom, pan = targetPan).lowered()
        if (targetZoom != zoom) {
            scope.launch { zoomState.animateTo(kept.zoom, GestureDefaults.snapBack(reducedMotion)) }
        }
        if (targetPan != pan) {
            scope.launch {
                panState.animateTo(
                    kept.pan,
                    GestureDefaults.release(reducedMotion, Offset.VisibilityThreshold),
                    initialVelocity = start
                )
            }
        }
    }

    /** Whether a one-finger [drag] moves the page: there is more of it that way. Otherwise it is left to the pager. */
    fun canDrag(base: PageProjection, drag: Offset): Boolean {
        val shown = projection(base)
        val pan = shown.pan
        val range = shown.panRange()
        return when {
            abs(drag.y) >= abs(drag.x) -> range.height > 0f
            drag.x > 0f -> pan.x < range.right - 1f
            else -> pan.x > range.left + 1f
        }
    }

    /** The view the page is in, or on its way to. */
    fun goal(base: PageProjection): PageProjection =
        base.lowered().copy(zoom = zoomState.targetValue, pan = panState.targetValue).raised(base.raise)

    /**
     * Goes to [target]'s zoom and pan. Both run on the same spring, so every point of the page travels in a straight
     * line, and a new target met on the way (the keyboard coming up) bends the motion instead of restarting it.
     */
    fun goTo(target: PageProjection, isAnimated: Boolean) {
        val kept = target.lowered()
        if (isAnimated && zoomState.targetValue == kept.zoom && panState.targetValue == kept.pan) return
        // Undispatched: the new spring takes the running one's speed before it is stopped.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (isAnimated) {
                zoomState.animateTo(kept.zoom, GestureDefaults.settle(ZOOM_THRESHOLD))
            } else {
                zoomState.snapTo(kept.zoom)
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (isAnimated) {
                panState.animateTo(kept.pan, GestureDefaults.settle(Offset.VisibilityThreshold))
            } else {
                panState.snapTo(kept.pan)
            }
        }
    }

    private fun banded(base: PageProjection, zoom: Float, raw: Offset): Offset {
        val range = base.copy(zoom = zoom).panRange()
        return Offset(
            RubberBand.banded(raw.x, range.left, range.right, base.containerSize.width),
            RubberBand.banded(raw.y, range.top, range.bottom, base.containerSize.height)
        )
    }
}

/** How the pages are held while a form is filled in. */
@Stable
class FormCloseUp {
    /**
     * How many px of the page the typing panel and the keyboard have hidden at most. Known from the second field on,
     * it lets the page go to its place in one move instead of following the keyboard up.
     */
    private var most by mutableIntStateOf(0)
    private var now by mutableIntStateOf(0)

    fun onCover(px: Int) {
        now = px.coerceAtLeast(0)
        most = maxOf(most, now)
    }

    /**
     * How much to keep clear of on a page [height] px high. With the phone on its side the keyboard leaves nothing
     * of the page to place a field in, so there the page is placed for what shows once the keyboard is closed.
     */
    fun coverOf(height: Float): Float = (if (most < height * MOST_COVER) most else now).toFloat()
        .coerceAtMost(height * MOST_COVER)

    /** Stays on between fields, so ticking a box or tapping beside one does not throw the page back to its full view. */
    var isKept by mutableStateOf(false)
}

/** With more than this much of the page hidden, too little is left to show a field in. */
private const val MOST_COVER = 0.85f

/** Fine enough that the last step of a zoom moves nothing by a whole pixel. */
private const val ZOOM_THRESHOLD = 0.0005f
