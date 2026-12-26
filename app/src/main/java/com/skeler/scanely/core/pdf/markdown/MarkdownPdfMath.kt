/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf.markdown

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ReplacementSpan
import com.skeler.scanely.core.pdf.MathPainter
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.math.MathEquation
import com.skeler.scanely.core.text.math.MathPicture
import kotlin.math.ceil

/** Equation letters are this much larger than the text's, whose small letters are taller for their size. */
private const val EQUATION_SCALE = 1.08f
private const val EQUATION_SIZE = 14f

/** An equation in a line of text longer than this, in ems, may go on in the next line. */
private const val WHOLE_EMS = 10f

/** On a line of its own, in the middle; one too long for the page is made smaller to fit. */
internal fun equation(pager: Pager, block: MdBlock.Equation, area: PdfArea) {
    val picture = MathEquation.read(block.latex).picture(pager.math, isDisplay = true)
    if (picture.width <= 0f) return
    val room = (CONTENT_BOTTOM - MARGIN).toFloat()
    val em = minOf(EQUATION_SIZE, area.width / picture.width, room / picture.height)
    val height = picture.height * em
    val canvas = pager.reserve(height)
    val x = area.left + (area.width - picture.width * em) / 2
    pager.math.draw(canvas, picture, x, pager.y + picture.ascent * em, em, TEXT_COLOR)
    pager.advance(height)
    pager.gap(BLOCK_GAP)
}

internal fun SpannableStringBuilder.appendEquation(equation: MathEquation, math: MathPainter) {
    equation.pieces(math, WHOLE_EMS).forEachIndexed { index, piece ->
        if (index > 0) append(' ')
        val start = length
        append(piece.text)
        val span = EquationSpan(piece.picture(math, isDisplay = false), math)
        if (length > start) setSpan(span, start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** An equation in a line of text, on its baseline. */
private class EquationSpan(private val picture: MathPicture, private val math: MathPainter) : ReplacementSpan() {

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val em = paint.textSize * EQUATION_SCALE
        if (fm != null) {
            paint.getFontMetricsInt(fm)
            fm.ascent = minOf(fm.ascent, -ceil(picture.ascent * em).toInt())
            fm.descent = maxOf(fm.descent, ceil(picture.descent * em).toInt())
            fm.top = fm.ascent
            fm.bottom = fm.descent
        }
        return ceil(picture.width * em).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint
    ) {
        math.draw(canvas, picture, x, y.toFloat(), paint.textSize * EQUATION_SCALE, paint.color)
    }
}
