/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.html2pdf

/** Paper sizes in thousandths of an inch, the unit PrintAttributes.MediaSize takes. */
enum class HtmlPaper(val widthMils: Int, val heightMils: Int) {
    A4(A4_WIDTH_MILS, A4_HEIGHT_MILS),
    LETTER(LETTER_WIDTH_MILS, LETTER_HEIGHT_MILS),
    LEGAL(LETTER_WIDTH_MILS, LEGAL_HEIGHT_MILS)
}

/** Margins in whole points. Normal is desktop Chrome's print default (1 cm, which Chrome floors to 28 pt). */
enum class HtmlMargins(val points: Int) {
    NONE(0),
    SMALL(SMALL_MARGIN_PT),
    NORMAL(NORMAL_MARGIN_PT)
}

/**
 * What the user chose on the options screen. [pastedHtml] is set when the user pasted markup
 * instead of picking a file; it then wins over any picked file.
 */
data class HtmlToPdfOptions(
    val paper: HtmlPaper = HtmlPaper.A4,
    val landscape: Boolean = false,
    val margins: HtmlMargins = HtmlMargins.NORMAL,
    val onePage: Boolean = false,
    val backgrounds: Boolean = true,
    val pastedHtml: String? = null
) {
    /** The paged geometry for these options. */
    fun pageGeometry(): PageGeometry {
        val width = if (landscape) paper.heightMils else paper.widthMils
        val height = if (landscape) paper.widthMils else paper.heightMils
        return PageGeometry(milsToPoints(width), milsToPoints(height), margins.points)
    }

    companion object {
        /**
         * Options from a harness job line ("a4 landscape margin-small onepage nobg"); unknown tokens
         * are ignored so a line written for a later build still runs. html_eval.py reads the same tokens.
         */
        fun fromTokens(tokens: List<String>): HtmlToPdfOptions = tokens.fold(HtmlToPdfOptions()) { o, token ->
            TOKENS[token.lowercase()]?.invoke(o) ?: o
        }

        private val TOKENS: Map<String, (HtmlToPdfOptions) -> HtmlToPdfOptions> = mapOf(
            "a4" to { o -> o.copy(paper = HtmlPaper.A4) },
            "letter" to { o -> o.copy(paper = HtmlPaper.LETTER) },
            "legal" to { o -> o.copy(paper = HtmlPaper.LEGAL) },
            "portrait" to { o -> o.copy(landscape = false) },
            "landscape" to { o -> o.copy(landscape = true) },
            "margin-none" to { o -> o.copy(margins = HtmlMargins.NONE) },
            "margin-small" to { o -> o.copy(margins = HtmlMargins.SMALL) },
            "margin-normal" to { o -> o.copy(margins = HtmlMargins.NORMAL) },
            "paged" to { o -> o.copy(onePage = false) },
            "onepage" to { o -> o.copy(onePage = true) },
            "bg" to { o -> o.copy(backgrounds = true) },
            "nobg" to { o -> o.copy(backgrounds = false) }
        )
    }
}

/**
 * One page size and its margins, in whole points.
 *
 * Whole points on purpose. WebView's PDF exporter (android_webview/browser/aw_pdf_exporter.cc)
 * truncates the media size to whole device dots, and converts the margins from dots to microns as
 * if a dot were a point — so margins only come out right at 72 dpi, and at 72 dpi a dot is a
 * point. DevTools' printToPDF also works at 72 dpi (pdf_print_utils.cc), ceiling the paper and
 * flooring the margins to whole points; giving it these exact numbers makes the two identical.
 */
data class PageGeometry(val widthPt: Int, val heightPt: Int, val marginPt: Int) {
    val widthMils: Int get() = pointsToMils(widthPt)
    val heightMils: Int get() = pointsToMils(heightPt)
    val marginMils: Int get() = pointsToMils(marginPt)

    /** The printable width in CSS pixels, the width the page is laid out at. */
    val contentWidthPx: Double get() = (widthPt - 2 * marginPt) * PX_PER_PT

    val contentHeightPx: Double get() = (heightPt - 2 * marginPt) * PX_PER_PT

    /**
     * The same width, tall enough for [contentHeightPx] CSS pixels of content on one page, or null
     * when that is taller than a PDF page may be (Acrobat refuses pages over 200 inches).
     */
    fun onePage(contentHeightPx: Double): PageGeometry? {
        val height = kotlin.math.ceil(contentHeightPx / PX_PER_PT).toInt() + 2 * marginPt + ONE_PAGE_SLACK_PT
        return if (height > MAX_PAGE_PT) null else copy(heightPt = maxOf(height, MIN_ONE_PAGE_PT))
    }

    companion object {
        const val PX_PER_PT = 96.0 / 72.0
        const val MAX_PAGE_PT = 14_400

        /** Rounding of the measured height must never push the last line onto a second page. */
        const val ONE_PAGE_SLACK_PT = 2
        private const val MIN_ONE_PAGE_PT = 72
    }
}

private const val MILS_PER_INCH = 1000
private const val POINTS_PER_INCH = 72

/** What WebView does with a mils value at 72 dpi: truncate to whole dots (= points). */
internal fun milsToPoints(mils: Int): Int = mils * POINTS_PER_INCH / MILS_PER_INCH

/** The smallest mils value that truncates back to [points]. */
internal fun pointsToMils(points: Int): Int = (points * MILS_PER_INCH + POINTS_PER_INCH - 1) / POINTS_PER_INCH

// ISO 216 A4 is 210 x 297 mm; US Letter 8.5 x 11 in; Legal 8.5 x 14 in.
private const val A4_WIDTH_MILS = 8268
private const val A4_HEIGHT_MILS = 11693
private const val LETTER_WIDTH_MILS = 8500
private const val LETTER_HEIGHT_MILS = 11000
private const val LEGAL_HEIGHT_MILS = 14000
private const val SMALL_MARGIN_PT = 14
private const val NORMAL_MARGIN_PT = 28
