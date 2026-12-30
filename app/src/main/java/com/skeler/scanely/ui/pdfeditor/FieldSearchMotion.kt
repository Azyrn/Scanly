/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R

/**
 * Shows that a page is still being looked over for places to fill in: a band of light goes down it, and a line
 * says what is going on. Without it the page looks ready, and like one with nothing to fill in.
 *
 * [pageOnScreen] is read while drawing, so the band stays on the page while it is zoomed.
 */
@Composable
fun FieldSearchMotion(isSearching: Boolean, pageOnScreen: () -> Rect) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = isSearching
    AnimatedVisibility(
        visibleState = shown,
        // A page that is searched at once never flashes it.
        enter = fadeIn(tween(ENTER_MS, delayMillis = WAIT_MS)),
        exit = fadeOut(tween(EXIT_MS))
    ) {
        // With animations off in the system settings the band rests at its end, below the page.
        val progress by rememberInfiniteTransition().animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SWEEP_MS, easing = EaseInOutSine))
        )
        val light = MaterialTheme.colorScheme.primary
        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                val page = pageOnScreen()
                val band = page.height * BAND_SHARE
                val foot = page.top + (page.height + band) * progress
                clipRect(page.left, page.top, page.right, page.bottom) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            listOf(Color.Transparent, light.copy(alpha = BAND_ALPHA)),
                            startY = foot - band,
                            endY = foot
                        ),
                        topLeft = Offset(page.left, foot - band),
                        size = Size(page.width, band)
                    )
                    drawRect(light, Offset(page.left, foot), Size(page.width, EDGE.toPx()))
                }
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 3.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.pdf_form_searching), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private const val WAIT_MS = 120
private const val ENTER_MS = 160
private const val EXIT_MS = 200
private const val SWEEP_MS = 1500
private const val BAND_SHARE = 0.22f
private const val BAND_ALPHA = 0.28f
private val EDGE = 2.dp
