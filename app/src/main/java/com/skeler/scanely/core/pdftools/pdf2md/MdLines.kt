/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink
import com.skeler.scanely.core.pdfeditor.engine.PdfiumPage
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactScripts
import com.skeler.scanely.core.pdftools.pdf2office.exact.GlyphText
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.pdftools.pdf2office.exact.Segment
import com.skeler.scanely.core.pdftools.pdf2office.exact.Token
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A run of one look on a line: a word or part of one. [x0]/[x1] are its extent on the page. */
internal class MdSpan(
    val text: String,
    val bold: Boolean,
    val italic: Boolean,
    val mono: Boolean,
    val link: PdfiumLink?,
    val spaceBefore: Boolean,
    val x0: Float,
    val x1: Float,
    val sizePt: Float
)

/**
 * One line of text (a segment of [ExactPageLayout]) in points from the page's top left. [baseline]
 * is the baseline's distance from the top; [rtl] lines read right to left, their spans already in
 * reading order.
 */
internal class MdLine(
    val spans: List<MdSpan>,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val baseline: Float,
    val sizePt: Float,
    val rtl: Boolean,
    val rotated: Boolean,
    val mcid: Int,
    val angleDeg: Int = 0
) {
    val text: String by lazy {
        buildString {
            spans.forEachIndexed { i, s ->
                if (i > 0 && s.spaceBefore) append(' ')
                append(s.text)
            }
        }
    }

    val letters: Int get() = spans.sumOf { s -> s.text.count(Char::isLetterOrDigit) }
    val allBold: Boolean get() = spans.all { it.bold || it.text.none(Char::isLetterOrDigit) } && spans.any { it.bold }
    val allMono: Boolean get() = spans.all { it.mono }

    /** The edge a line of its direction starts from, mirrored for right-to-left text so both compare alike. */
    val start: Float get() = if (rtl) -right else left
    val end: Float get() = if (rtl) -left else right
}

/** Pdfium's characters prepared for Markdown, then the page's lines as [MdLine]s. */
internal object MdLines {

    /**
     * The page as the exact layout should read it for Markdown: text inside form XObjects is content
     * here (the Word writer leaves it in the background picture), and an invisible text layer (an OCR
     * layer under a scan) is the page's text when the page shows almost none of its own.
     */
    fun prepare(page: PdfiumPage): PdfiumPage {
        val visible = page.chars.count { it.flags and FLAG_INVISIBLE == 0 && !it.generated && it.code > ' '.code }
        // A scan with an OCR layer often shows a few words of its own (a stamp): the layer is still its text.
        val invisible = page.chars.count { it.flags and FLAG_INVISIBLE != 0 && it.code > ' '.code }
        val useInvisible = visible < MIN_VISIBLE_CHARS || invisible > visible * INVISIBLE_MAJORITY
        val rtl = page.chars.any { ExactScripts.isRtl(it.code) }
        val lineHeights = type3LineHeights(page.chars)
        val chars = page.chars.filterIndexed { i, c -> !(rtl && joinedGap(page.chars, i, c)) }
            .mapNotNull { c ->
                val height = if (c.effectiveSize in MIN_TINY_EM..1f) lineHeights[c.originY.toInt()] else null
                prepared(c, useInvisible, rtl, height)
            }
        val programs = if (page.fontPrograms.isNotEmpty() && onlyDropsDots(page)) emptyList() else page.fontPrograms
        return PdfiumPage(page.widthPt, page.heightPt, chars, page.rules, programs, page.glyphIds, page.tags)
    }

    // Type 3 glyphs can draw many points tall with a sub-point nominal em.
    private fun type3LineHeights(chars: List<PdfiumChar>): Map<Int, Float> {
        val tiny = chars.filter {
            !it.generated && it.effectiveSize in MIN_TINY_EM..1f && it.top - it.bottom > 4f * it.effectiveSize
        }
        return tiny.groupBy { it.originY.toInt() }.mapValues { (_, row) ->
            val heights = row.map { it.top - it.bottom }.sorted()
            heights[heights.size / 2] * EM_PER_GLYPH_HEIGHT
        }
    }

    /**
     * A space inside an Arabic word. Browsers draw a word's letters as runs of their own, each shifted
     * on the baseline as the font joins them, and put a space of no width on the origin of the letter
     * that starts a run (a glyph the font has no character for); pdfium also makes one up at a run's
     * end. A word space sits in the gap between two letters, not on one's origin.
     */
    private fun joinedGap(chars: List<PdfiumChar>, i: Int, c: PdfiumChar): Boolean {
        if (c.code != ' '.code || !c.generated && c.right - c.left > NO_WIDTH_PT) return false
        return (i - ORIGIN_WINDOW..i + ORIGIN_WINDOW).mapNotNull {
            if (it == i) {
                null
            } else {
                chars.getOrNull(
                    it
                )
            }
        }.any { n ->
            ExactScripts.isArabic(n.code) && abs(n.originX - c.originX) < SAME_ORIGIN_PT &&
                abs(n.originY - c.originY) < n.effectiveSize * HALF
        }
    }

    /**
     * Rebuilding Arabic text from the fonts ([GlyphText], for Word's wrong text mappings) misreads fonts
     * that draw a letter's dots as glyphs of their own (Noto Sans Arabic does): it gives the dotless
     * skeleton of a letter the PDF named right. When that is all a rebuild would change, the page keeps
     * the PDF's own text.
     */
    private fun onlyDropsDots(page: PdfiumPage): Boolean {
        val rebuilt = GlyphText.recover(page)
        if (rebuilt === page.chars || rebuilt.size != page.chars.size) return false
        var changed = 0
        var dots = 0
        for (i in rebuilt.indices) {
            val was = page.chars[i].code
            val now = rebuilt[i].code
            if (was == now) continue
            changed++
            if (ArabicSkeleton.of(was) == ArabicSkeleton.of(now)) dots++
        }
        return changed > 0 && dots * 2 >= changed
    }

    @Suppress("CyclomaticComplexMethod", "ComplexCondition")
    private fun prepared(c: PdfiumChar, useInvisible: Boolean, rtl: Boolean, height: Float?): PdfiumChar? {
        if (c.flags and FLAG_INVISIBLE != 0 && !useInvisible) return null
        // pdfium breaks a line wherever a glyph sits off the baseline, as joined scripts' glyphs do; the
        // layout finds lines by their baselines itself, and a break there would cut a word's letters apart.
        if (rtl && c.generated && (c.code == '\r'.code || c.code == '\n'.code)) return null
        val flags = c.flags and (FLAG_IN_FORM or FLAG_INVISIBLE).inv()
        // pdfium marks every hyphen that ends a line, a compound's too: a plain hyphen, which the writer
        // keeps or drops by the document's own words ([MdInline]).
        val code = if (c.code == PDFIUM_HYPHEN || c.code == PDFIUM_LINE_END_HYPHEN) '-'.code else c.code
        if (!c.invisible && height == null) {
            return if (flags == c.flags && code == c.code) c else c.withCode(code, flags)
        }
        // The search layer's placeholder font has no relation to the painted text.
        return PdfiumChar(
            code, c.originX, c.originY, c.left, c.bottom, c.right, c.top,
            if (height == null) c.size else c.size * height / c.effectiveSize,
            c.matrixA, c.matrixB, c.matrixC, c.matrixD, if (c.invisible) "" else c.font,
            if (c.invisible) 0 else c.fontFlags, if (c.invisible) 0 else c.weight, c.argb, flags, c.renderMode,
            c.inkLeft, c.inkBottom, c.inkRight, c.inkTop, c.fontProgram, c.mcid
        )
    }

    fun lines(layout: ExactPageLayout, links: List<PdfiumLink>): List<MdLine> =
        layout.blocks.flatMap { block -> block.lines }.filter { it.tokens.isNotEmpty() }.map {
            line(
                it,
                layout.heightPt,
                links
            )
        }

    fun line(segment: Segment, pageHeight: Float, links: List<PdfiumLink>): MdLine {
        val spans = segment.tokens.map { span(it, segment, links) }
        // The size of the line's prose: inline code is often set smaller, and a line that is mostly a
        // code span must still read as a line of its paragraph.
        val prose = spans.filter { !it.mono }
        val size = (prose.filter { s -> s.text.any(Char::isLetterOrDigit) }.ifEmpty { prose })
            .groupBy { it.sizePt }.maxByOrNull { (_, s) -> s.sumOf { it.text.length } }?.key ?: segment.sizePt
        if (segment.angleDeg == 0) {
            val baseline = pageHeight - segment.baselineV
            return MdLine(
                spans, segment.u0, baseline - size * ASCENT, segment.u1, baseline + size * DESCENT, baseline, size,
                segment.rtl, false, segment.tokens.first().mcid
            )
        }
        // Turned text: its box on the page from the corners of its extent along and across the baseline.
        val radians = Math.toRadians(segment.angleDeg.toDouble())
        val dx = cos(radians).toFloat()
        val dy = sin(radians).toFloat()
        val xs = FloatArray(CORNERS)
        val ys = FloatArray(CORNERS)
        var i = 0
        for (u in floatArrayOf(segment.u0, segment.u1)) {
            for (v in floatArrayOf(segment.baselineV - size * DESCENT, segment.baselineV + size * ASCENT)) {
                xs[i] = u * dx - v * dy
                ys[i] = pageHeight - (u * dy + v * dx)
                i++
            }
        }
        return MdLine(
            spans, xs.min(), ys.min(), xs.max(), ys.max(), ys.max(), size, segment.rtl, true,
            segment.tokens.first().mcid, segment.angleDeg
        )
    }

    private fun span(token: Token, segment: Segment, links: List<PdfiumLink>): MdSpan {
        val link = if (segment.angleDeg == 0 && links.isNotEmpty()) linkAt(token, segment, links) else null
        return MdSpan(
            token.text, token.style.bold, token.style.italic, token.style.family == OfficeFamily.COURIER, link,
            token.spaceBefore, token.u0, token.u1, token.style.sizePt
        )
    }

    /** The link whose hot area holds the token's middle. */
    private fun linkAt(token: Token, segment: Segment, links: List<PdfiumLink>): PdfiumLink? {
        val x = (token.u0 + token.u1) / 2
        val y = segment.baselineV + segment.sizePt * LINK_HEIGHT
        return links.firstOrNull {
            x in it.left - LINK_SLACK..it.right + LINK_SLACK && y in it.bottom - LINK_SLACK..it.top + LINK_SLACK
        }
    }

    // PdfiumChar's flag bits (cpp/pdfium_layer.cpp): inside a form XObject, drawn invisibly.
    private const val FLAG_IN_FORM = 2
    private const val FLAG_INVISIBLE = 4
    private const val PDFIUM_HYPHEN = 0x02
    private const val PDFIUM_LINE_END_HYPHEN = 0xFFFE
    private const val MIN_VISIBLE_CHARS = 20
    private const val INVISIBLE_MAJORITY = 2
    private const val NO_WIDTH_PT = 0.01f
    private const val SAME_ORIGIN_PT = 0.3f
    private const val HALF = 0.5f
    private const val ORIGIN_WINDOW = 3
    private const val MIN_TINY_EM = 0.001f
    private const val EM_PER_GLYPH_HEIGHT = 1.4f
    const val ASCENT = 0.8f
    const val DESCENT = 0.25f
    private const val CORNERS = 4
    private const val LINK_HEIGHT = 0.3f
    private const val LINK_SLACK = 1f
}
