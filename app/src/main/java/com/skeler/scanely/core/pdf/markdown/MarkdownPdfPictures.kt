/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdf.markdown

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ReplacementSpan
import com.skeler.scanely.core.pictures.decodePicture
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.text.MdPictures
import com.skeler.scanely.core.text.MdSize
import kotlin.math.ceil

/** Points in a page pixel. */
private const val POINTS = 0.75f

/** Pixels in a point of the page: 216 dots an inch. */
private const val SHARPNESS = 3

/** All pictures of a file stay in memory until it is written, so together they get this many pixels: 96 MB. */
private const val ALL_PIXELS = 24_000_000f
private const val MAX_HEIGHT = (CONTENT_BOTTOM - MARGIN) * 0.95f

/** The middle of the small letters over the baseline, in ems. */
private const val LINE_MIDDLE = 0.35f

/** The pictures drawn into one file, each read once however often it is shown. */
internal class PdfPictures(private val pictures: MdPictures) {
    private val read = HashMap<String, Bitmap?>()

    /** Null when there is none, and its name is written instead. */
    fun of(image: MdBlock.Image, maxWidth: Float): PdfPicture? {
        val picture = pictures[image.url] ?: return null
        val bitmap = read.getOrPut(image.url) {
            decodePicture(picture, CONTENT_WIDTH * SHARPNESS, ALL_PIXELS / pictures.size)
        } ?: return null
        return PdfPicture(bitmap, picture.sizeIn(image).scaled(POINTS).within(maxWidth, MAX_HEIGHT))
    }
}

internal class PdfPicture(private val bitmap: Bitmap, val size: MdSize) {
    fun draw(canvas: Canvas, x: Float, y: Float) =
        canvas.drawBitmap(bitmap, null, RectF(x, y, x + size.width, y + size.height), Paint(Paint.FILTER_BITMAP_FLAG))
}

/** On a line of its own, at the side its text would start from. False when it can't be drawn. */
internal fun picture(pager: Pager, block: MdBlock.Image, area: PdfArea): Boolean {
    val picture = pager.pictures.of(block, area.width) ?: return false
    val canvas = pager.reserve(picture.size.height)
    picture.draw(canvas, area.left, pager.y)
    pager.advance(picture.size.height)
    pager.gap(BLOCK_GAP)
    return true
}

/** False when it can't be drawn. */
internal fun SpannableStringBuilder.appendPicture(image: MdBlock.Image, pager: Pager, width: Float): Boolean {
    val picture = pager.pictures.of(image, width) ?: return false
    val start = length
    append(image.label)
    setSpan(PictureSpan(picture), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    return true
}

/** A picture in a line of text, its middle at the middle of the letters. */
private class PictureSpan(private val picture: PdfPicture) : ReplacementSpan() {
    private fun top(paint: Paint) = -paint.textSize * LINE_MIDDLE - picture.size.height / 2

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) {
            paint.getFontMetricsInt(fm)
            fm.ascent = minOf(fm.ascent, top(paint).toInt() - 1)
            fm.descent = maxOf(fm.descent, ceil(top(paint) + picture.size.height).toInt())
            fm.top = fm.ascent
            fm.bottom = fm.descent
        }
        return picture.size.width.toInt()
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
    ) = picture.draw(canvas, x, y + top(paint))
}
