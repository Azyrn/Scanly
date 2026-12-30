/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.skeler.scanely.core.text.hasArabic

/** Words printed on a page in one style, and where: [box] is their ink, in points of the page as shown. */
data class PrintRun(
    val box: Rect,
    val style: FormTextStyle,
    val isArabic: Boolean = false,
    val letters: Int = MIN_LETTERS
) {
    companion object {
        /** Fewer letters than this are the number of a line or a unit, not words anyone reads the style from. */
        const val MIN_LETTERS = 3
    }
}

/** What is printed on a page, as far as it says how an answer typed there should look. */
class PagePrint(private val runs: List<PrintRun>) {

    val isEmpty: Boolean get() = runs.isEmpty()

    /** The size most of the page is printed in. */
    private val usualPt: Float = runs.groupingBy { it.style.sizePt }
        .fold(0) { letters, run -> letters + run.letters }
        .maxByOrNull { it.value }?.key ?: 0f

    /** The style of the print nearest to [box] for [typed] text in it; null on a page with none. */
    fun styleFor(box: Rect, typed: String): FormTextStyle? {
        val plain = labelsNear(box)
        val nearest = plain.nearest(box) ?: return null
        val isArabic = hasArabic(typed)
        if (nearest.isArabic == isArabic) return nearest.style
        // On a form in two languages an answer follows the label in its own script, which is as a rule the farther one.
        val kin = plain.filter { it.isArabic == isArabic }.nearest(box) ?: return nearest.style
        val isBeside = box.gapTo(kin.box) <= box.gapTo(nearest.box) + SCRIPT_REACH_PT
        return if (isBeside) kin.style else nearest.style.copy(face = kin.style.face.copy(isBold = nearest.isBold))
    }

    /** The print that can be the label of [box]: the title of a form can stand right above its first line. */
    private fun labelsNear(box: Rect): List<PrintRun> {
        val beside = runs.filter {
            it.isUpTo(LARGEST_SHARE) && it.box.center.y in box.top..box.bottom && box.gapTo(it.box) <= BESIDE_PT
        }
        val largest = if (beside.any { it.isUpTo(HEADING_SHARE) }) HEADING_SHARE else LARGEST_SHARE
        return runs.filter { it.isUpTo(largest) || it in beside }.ifEmpty { runs }
    }

    private fun PrintRun.isUpTo(share: Float) = style.sizePt <= usualPt * share

    private val PrintRun.isBold get() = style.face.isBold

    /** Of what is about equally near, the longest: it is the label, and the other a word beside it. */
    private fun List<PrintRun>.nearest(box: Rect): PrintRun? {
        // What is printed under a line is the label or the heading of the next one.
        fun gapOf(run: PrintRun) = box.gapTo(run.box) + if (run.box.center.y > box.bottom) BELOW_PT else 0f
        val least = minOfOrNull(::gapOf) ?: return null
        return filter { gapOf(it) <= least + SAME_GAP_PT }.maxByOrNull { it.letters }
    }

    private companion object {
        const val LARGEST_SHARE = 1.6f
        const val HEADING_SHARE = 1.2f
        const val BESIDE_PT = 150f
        const val SCRIPT_REACH_PT = 150f
        const val SAME_GAP_PT = 1.5f
        const val BELOW_PT = 10f
    }
}

/** The room between two boxes; zero when they touch. */
internal fun Rect.gapTo(other: Rect): Float = Offset(
    maxOf(other.left - right, left - other.right, 0f),
    maxOf(other.top - bottom, top - other.bottom, 0f)
).getDistance()
