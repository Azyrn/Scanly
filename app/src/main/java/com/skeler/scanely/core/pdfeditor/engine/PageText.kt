/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.engine

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.util.LruCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withTranslation
import com.skeler.scanely.core.pdfeditor.form.FormTextStyle
import com.skeler.scanely.core.pdfeditor.form.PrintFace
import com.skeler.scanely.core.pdfeditor.form.face
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.TextFit
import com.skeler.scanely.core.pdftools.pdf2office.exact.OfficeFamily
import com.skeler.scanely.core.text.ARABIC_WORDS
import com.skeler.scanely.core.text.hasArabic
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlin.math.ceil
import android.graphics.Rect as PixelRect

/** Typed text in its place on a page, in page points. */
data class PlacedText(
    val box: Rect,
    val text: String,
    val style: FormTextStyle,
    val baselinePt: Float?,
    /**
     * The width the text should *try* to occupy; [box] is the width it is allowed to use. For a replacement those
     * differ: it aims to fit the space the old run vacated, so nothing to its right is disturbed, but may run on to
     * the margin rather than wrap.
     */
    val fitWidthPt: Float = box.width,
    val tiltDegrees: Float = 0f,
    val isOneLine: Boolean = false
)

fun PdfEdit.TextBox.placed() = PlacedText(
    box = box,
    text = text,
    style = FormTextStyle(face, sizePt, color.toArgb()),
    baselinePt = baselinePt,
    fitWidthPt = if (isBlock) Float.MAX_VALUE else box.width,
    tiltDegrees = tiltDegrees,
    isOneLine = isOneLine
)

fun PdfEdit.ReplaceText.placed() = PlacedText(
    box = textBox,
    text = replacement,
    style = FormTextStyle(font.face, sizePt, color.toArgb()),
    baselinePt = baselinePt,
    fitWidthPt = cover.width
)

/** How large the bundled faces draw a text. */
interface LetterMeasure {
    /** The width of [text] on one line, in points. */
    fun widthOf(face: PrintFace, text: String, sizePt: Float): Float

    /** The ink of [text] at one point per em, from where its baseline starts, y down. */
    fun inkOf(face: PrintFace, text: String): Rect
}

/**
 * Draws and measures typed text. The screen and the saved file both use this one class, so what is seen while
 * typing is what is written. Each has an instance of its own, because a laid out text can't be drawn twice at once.
 */
class PageText @Inject constructor(@param:ApplicationContext private val context: Context) : LetterMeasure {

    private val typefaces = ConcurrentHashMap<String, Typeface>()

    /** A pinch draws every text again with each frame, and laying it out is most of that work. */
    private val layouts = LruCache<PlacedText, StaticLayout>(CACHED_LAYOUTS)

    /** For text drawn without its [styled] spans, [text] says which script the paint is for. */
    fun paint(face: PrintFace, text: String = ""): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        val isArabic = hasArabic(text)
        typeface = if (isArabic) arabicFor(face) else typeface(face.asset)
        if (face.isNarrow && !isArabic) textScaleX = NARROW_WIDTH
    }

    /** [text] with its Arabic words in the bundled Arabic face: [face] has none, and phones each bring another. */
    fun styled(text: String, face: PrintFace): CharSequence {
        val words = ARABIC_WORDS.findAll(text).toList()
        if (words.isEmpty()) return text
        val arabic = arabicFor(face)
        return SpannableString(text).apply {
            words.forEach {
                setSpan(FaceSpan(arabic), it.range.first, it.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    override fun widthOf(face: PrintFace, text: String, sizePt: Float): Float {
        val paint = paint(face).apply { textSize = sizePt * TextFit.UNITS }
        return Layout.getDesiredWidth(styled(text, face), paint) / TextFit.UNITS
    }

    override fun inkOf(face: PrintFace, text: String): Rect {
        val paint = paint(face, text).apply { textSize = INK_UNITS }
        val ink = PixelRect().also { paint.getTextBounds(text, 0, text.length, it) }
        return Rect(ink.left / INK_UNITS, ink.top / INK_UNITS, ink.right / INK_UNITS, ink.bottom / INK_UNITS)
    }

    fun draw(canvas: Canvas, placed: PlacedText) {
        if (placed.text.isEmpty()) return
        val layout = layouts[placed] ?: layout(placed).also { layouts.put(placed, it) }
        // Anchoring on the baseline rather than the box top is what keeps a replacement sitting on
        // the same line as the text around it: the gap between a line box's top and its baseline is
        // roughly a fifth of the size, which is a whole line's worth of drift on a dense page.
        val top = placed.baselinePt?.let { it - layout.getLineBaseline(0) / TextFit.UNITS } ?: placed.box.top
        canvas.withTranslation(placed.box.left, top) {
            if (placed.tiltDegrees != 0f) rotate(placed.tiltDegrees, 0f, (placed.baselinePt ?: top) - top)
            scale(1 / TextFit.UNITS, 1 / TextFit.UNITS)
            layout.draw(this)
        }
    }

    private fun layout(placed: PlacedText): StaticLayout {
        val text = styled(placed.text, placed.style.face)
        val paint = paint(placed.style.face).apply {
            color = placed.style.argb
            textSize = placed.style.sizePt * TextFit.UNITS
        }
        val fitted = TextFit.fittedSize(
            placed.style.sizePt,
            Layout.getDesiredWidth(text, paint) / TextFit.UNITS,
            placed.fitWidthPt,
            placed.isOneLine
        )
        paint.textSize = fitted * TextFit.UNITS
        val width = ceil(placed.box.width * TextFit.UNITS).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
    }

    private fun arabicFor(face: PrintFace) =
        typeface(if (face.isBold) OfficeFamily.ARABIC_BOLD else OfficeFamily.ARABIC_REGULAR)

    private fun typeface(asset: String): Typeface = typefaces.getOrPut(asset) {
        runCatching { Typeface.createFromAsset(context.assets, asset) }.getOrDefault(Typeface.DEFAULT)
    }

    private companion object {
        /** Arial Narrow against Arial. */
        const val NARROW_WIDTH = 0.82f
        const val INK_UNITS = 200f
        const val CACHED_LAYOUTS = 200
    }
}

/** One typeface for part of a text; Android's own span for it needs a newer version than the app does. */
private class FaceSpan(private val face: Typeface) : MetricAffectingSpan() {
    override fun updateMeasureState(paint: TextPaint) = apply(paint)
    override fun updateDrawState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        paint.typeface = face
        paint.textScaleX = 1f
    }
}
