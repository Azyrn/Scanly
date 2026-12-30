/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.skeler.scanely.core.pdfeditor.engine.LetterMeasure
import com.skeler.scanely.core.pdfeditor.engine.PageTurn
import com.skeler.scanely.core.pdfeditor.engine.PdfiumChar
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.text.hasArabic
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads the styles of a page's own text: the font and size its characters name, corrected by how large they are
 * really drawn, because the bundled face that stands in for a font can have smaller or wider letters than it.
 */
internal class DigitalPrint(private val turn: PageTurn, private val measure: LetterMeasure) {

    private val rises = mutableMapOf<Pair<PrintFace, String>, Float>()

    /** Null when too little of the page is text to call it printed, as on a scan. */
    fun read(chars: List<PdfiumChar>): PagePrint? {
        val seen = chars
            .filter { it.renderMode != INVISIBLE && !it.generated && !Character.isWhitespace(it.code) }
            .map(::Glyph)
        if (seen.size < MIN_PRINT) return null
        val runs = mutableListOf<MutableList<Glyph>>()
        seen.filter { it.isReadable }.forEach { glyph ->
            val last = runs.lastOrNull()?.last()
            if (last != null && last.isFollowedBy(glyph)) runs.last() += glyph else runs += mutableListOf(glyph)
        }
        return PagePrint(runs.mapNotNull(::runOf))
    }

    private fun runOf(glyphs: List<Glyph>): PrintRun? {
        val letters = glyphs.filter { Character.isLetter(it.char.code) }
        if (letters.size < PrintRun.MIN_LETTERS) return null
        val first = glyphs.first().char
        val named = PrintFace.named(first.font, first.fontFlags).copy(
            isBold = OfficeFamily.isBold(first.font, first.fontFlags, first.weight),
            // Notes for the reader are what is printed in italics, never the answers.
            isItalic = false
        )
        val isArabic = letters.count { hasArabic(it.text) } * 2 > letters.size
        val face = if (isArabic || named.isNarrow) named else byWidth(named, letters)
        val size = first.effectiveSize * drawnShare(face, letters)
        return PrintRun(
            box = Rect(
                glyphs.minOf { it.box.left },
                glyphs.minOf { it.box.top },
                glyphs.maxOf { it.box.right },
                glyphs.maxOf { it.box.bottom }
            ),
            style = FormTextStyle(face, (size * SIZE_STEPS).roundToInt() / SIZE_STEPS, first.argb or OPAQUE),
            isArabic = isArabic,
            letters = letters.size
        )
    }

    /** Many files rename their fonts to nothing that says what they are; their letters still have its widths. */
    private fun byWidth(named: PrintFace, letters: List<Glyph>): PrintFace {
        val sample = letters.take(MAX_SAMPLE)
        fun unlike(face: PrintFace): Float {
            val printed = sample.sumOf { ((it.char.right - it.char.left) / it.char.effectiveSize).toDouble() }
            val apart = sample.sumOf {
                val own = (it.char.right - it.char.left) / it.char.effectiveSize
                abs(own - measure.widthOf(face, it.text, 1f)).toDouble()
            }
            return (apart / max(printed, MIN_EM)).toFloat()
        }
        if (sample.size < MIN_WIDTHS || unlike(named) <= NEAR_WIDTH) return named
        val alike = OfficeFamily.entries.map { named.copy(family = it) }.minBy(::unlike)
        return if (unlike(alike) <= SAME_WIDTH) alike else named
    }

    /** How much larger the letters stand on the page than [face] would draw them at the same size. */
    private fun drawnShare(face: PrintFace, letters: List<Glyph>): Float {
        val shares = letters.asSequence()
            .filter { !hasArabic(it.text) || it.text in TALL_ARABIC }
            .take(MAX_SAMPLE)
            .mapNotNull { glyph ->
                val own = rises.getOrPut(face to glyph.text) { -measure.inkOf(face, glyph.text).top }
                val share = (glyph.base.y - glyph.box.top) / (own * glyph.char.effectiveSize)
                share.takeIf { own > MIN_RISE && it in LEAST_SHARE..MOST_SHARE }
            }
            .sorted().toList()
        if (shares.isEmpty()) return 1f
        // Letters that disagree about it have boxes that don't fit them, not another size.
        val isSure = shares[shares.size * 3 / QUARTERS] <= shares[shares.size / QUARTERS] * SURE
        val share = shares[shares.size / 2]
        return if (isSure && abs(share - 1f) > SAME_SHARE) share else 1f
    }

    /** A character with its place on the page as shown. */
    private inner class Glyph(val char: PdfiumChar) {
        val box: Rect = turn.shown(char.inkLeft, char.inkBottom, char.inkRight, char.inkTop)
        val base: Offset = turn.shown(char.originX, char.originY)

        /** The letter itself: Arabic is often stored as the shape it takes in its word. */
        val text: String = Normalizer.normalize(String(Character.toChars(max(char.code, 0))), Normalizer.Form.NFKC)

        /** Dark enough to be ink on paper and not on a coloured bar, level, and of a size to read. */
        val isReadable: Boolean
            get() {
                val along = turn.shown(char.originX + char.matrixA, char.originY + char.matrixB) - base
                val isLevel = along.x > 0f && abs(along.y) <= along.x * LEVEL
                return isLevel && lumaOf(char.argb) <= DARK && char.effectiveSize in READABLE_PT
            }

        fun isFollowedBy(next: Glyph): Boolean {
            val gap = max(next.box.left - box.right, box.left - next.box.right)
            return char.font == next.char.font && char.argb == next.char.argb &&
                abs(char.effectiveSize - next.char.effectiveSize) < SAME_SIZE_PT &&
                abs(next.base.y - base.y) < SAME_LINE_PT && gap < char.effectiveSize * WIDEST_SPACE
        }
    }

    private companion object {
        const val INVISIBLE = 3
        const val MIN_PRINT = 20
        const val MAX_SAMPLE = 40
        const val MIN_WIDTHS = 6
        const val NEAR_WIDTH = 0.05f
        const val SAME_WIDTH = 0.012f
        const val MIN_EM = 0.001
        const val SIZE_STEPS = 10f
        const val OPAQUE = 0xFF shl 24
        const val MIN_RISE = 0.3f
        const val LEAST_SHARE = 0.6f
        const val MOST_SHARE = 1.5f
        const val SAME_SHARE = 0.03f
        const val QUARTERS = 4
        const val SURE = 1.2f
        const val LEVEL = 0.05f
        const val DARK = 170
        const val SAME_SIZE_PT = 0.1f
        const val SAME_LINE_PT = 1f
        const val WIDEST_SPACE = 1.2f
        val READABLE_PT = 4f..72f

        /** The letters that reach the full height whatever stands beside them. */
        val TALL_ARABIC = setOf("ا", "ل")
    }
}

/** Brightness of a colour, 0 to 255. */
internal fun lumaOf(argb: Int): Int {
    val red = argb shr RED_SHIFT and BYTE
    val green = argb shr GREEN_SHIFT and BYTE
    return (red * RED_PARTS + green * GREEN_PARTS + (argb and BYTE) * BLUE_PARTS) / PERCENT
}

private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val RED_PARTS = 30
private const val GREEN_PARTS = 59
private const val BLUE_PARTS = 11
private const val PERCENT = 100
