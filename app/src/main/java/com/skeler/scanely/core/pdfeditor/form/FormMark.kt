/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset

/**
 * A mark made by hand on a form that is only paper: a scan, or a PDF without real fields.
 * [points] are the two ends of each straight stroke, in hundredths of its side.
 */
enum class FormMark(private val points: String) {
    TICK("8,55 38,86 38,86 94,14"),
    CROSS("12,12 88,88 88,12 12,88"),

    /** One stroke of almost no length, which its round ends make a dot. */
    DOT("50,50 51,50");

    /** The strokes in a box of one by one, from the top left. */
    val strokes: List<Pair<Offset, Offset>>
        get() = points.split(' ')
            .map { point -> point.split(',').map { it.toInt() / HUNDRED }.let { (x, y) -> Offset(x, y) } }
            .chunked(2) { (from, to) -> from to to }

    private companion object {
        const val HUNDRED = 100f
    }
}
