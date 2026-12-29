/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.icu.text.BreakIterator
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import com.skeler.scanely.core.pdfeditor.model.TextFit.UNITS
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** One box to draw and the value it shows. */
data class FormLook(val field: FormField, val widget: FormWidget, val value: String)

/**
 * Draws what filled fields look like, one page per box, for `Qpdf.nativeFillForm` to put in the file.
 *
 * Android's own text engine does it because a PDF viewer would otherwise draw the value with the form's
 * font, which for most forms has no letters beyond Latin and never joins Arabic ones.
 */
@Singleton
class FormAppearance @Inject constructor(@param:ApplicationContext private val context: Context) {

    private val typefaces = mutableMapOf<String, Typeface>()

    fun compose(looks: List<FormLook>, output: File) {
        val document = PdfDocument()
        try {
            looks.forEachIndexed { index, look ->
                val width = look.widget.widthPt
                val height = look.widget.heightPt
                val info = PdfDocument.PageInfo.Builder(
                    ceil(width).toInt().coerceAtLeast(1),
                    ceil(height).toInt().coerceAtLeast(1),
                    index + 1
                ).create()
                val page = document.startPage(info)
                page.canvas.withClip(0f, 0f, width, height) { draw(this, look, width, height) }
                document.finishPage(page)
            }
            output.outputStream().use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }

    private fun draw(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        drawBox(canvas, look.widget, width, height)
        when {
            look.field.type.isSwitch -> drawMark(canvas, look, width, height)
            look.value.isEmpty() && !look.field.isList && !look.field.isComb -> Unit
            look.field.isList -> drawList(canvas, look, width, height)
            look.field.isComb -> drawComb(canvas, look, width, height)
            look.field.input == FormInput.MULTILINE -> drawParagraph(canvas, look, width, height)
            else -> drawLine(canvas, look, width, height)
        }
    }

    /** The background and frame are part of a field's look, so a new look has to repeat them. */
    private fun drawBox(canvas: Canvas, widget: FormWidget, width: Float, height: Float) {
        widget.fillArgb?.let { canvas.drawRect(0f, 0f, width, height, fill(it)) }
        val border = widget.borderArgb ?: return
        val line = widget.borderWidthPt
        if (line <= 0f) return
        val paint = fill(border).apply {
            style = Paint.Style.STROKE
            strokeWidth = line
        }
        if (widget.isUnderlined) {
            canvas.drawLine(0f, height - line / 2, width, height - line / 2, paint)
        } else {
            canvas.drawRect(line / 2, line / 2, width - line / 2, height - line / 2, paint)
        }
    }

    private fun drawLine(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        val field = look.field
        val shown = field.shown(look.value).replace(LINE_BREAKS, " ")
        val text = if (field.input == FormInput.PASSWORD) "*".repeat(shown.length) else shown
        val inset = look.widget.inset
        val room = max(1f, width - 2 * inset)
        val paint = paintFor(field)
        // The size the form sets, or as large as the box holds up to ordinary print; then narrower until it fits.
        val tall = max(MIN_TEXT_PT, (height - 2 * look.widget.frame) / LINE_HEIGHT)
        val wanted = field.style.sizePt.takeIf { it > 0f } ?: AUTO_TEXT_PT
        paint.textSize = min(wanted, tall) * UNITS
        val measured = paint.measureText(text)
        if (measured > room * UNITS) {
            paint.textSize = max(MIN_TEXT_PT * UNITS, paint.textSize * room * UNITS / measured * FIT_SLACK)
        }
        val layout = layout(text, paint, max(room * UNITS, ceil(paint.measureText(text)) + 1f), field.align)
        val top = baseline(text, paint, look, height) - layout.getLineBaseline(0) / UNITS
        inUnits(canvas, inset, top) { layout.draw(it) }
    }

    /** Where Acrobat puts the line, so a form filled here and one filled there look the same. */
    private fun baseline(text: String, paint: Paint, look: FormLook, height: Float): Float {
        val drop = if (look.field.style.face.isBold) BOLD_DROP else DROP
        val ink = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
        // Letters that hang lower than Latin ones, as many Arabic ones do, must not be cut off by the box.
        return min(height / 2 + drop * paint.textSize / UNITS, height - look.widget.frame - ink.bottom / UNITS)
    }

    private fun drawParagraph(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        val field = look.field
        val inset = look.widget.inset
        val paint = paintFor(field)
        var size = field.style.sizePt.takeIf { it > 0f } ?: AUTO_TEXT_PT
        var layout: StaticLayout
        do {
            paint.textSize = size * UNITS
            layout = layout(look.value, paint, max(1f, width - 2 * inset) * UNITS, field.align)
            size -= PARAGRAPH_STEP_PT
        } while (layout.height > (height - 2 * inset) * UNITS && size >= MIN_TEXT_PT)
        inUnits(canvas, inset, inset) { layout.draw(it) }
    }

    private fun drawComb(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        val field = look.field
        val cell = width / field.maxLength
        drawCombLines(canvas, look, cell, height)
        val paint = paintFor(field).apply { textAlign = Paint.Align.CENTER }
        val wanted = field.style.sizePt.takeIf { it > 0f } ?: AUTO_TEXT_PT
        paint.textSize = min(wanted, (height - 2 * look.widget.frame) / LINE_HEIGHT) * UNITS
        val letters = graphemes(field.shown(look.value)).take(field.maxLength)
        val fromRight = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(look.value, 0, look.value.length)
        val baseline = baseline(letters.joinToString(""), paint, look, height) * UNITS
        inUnits(canvas, 0f, 0f) { scaled ->
            letters.forEachIndexed { i, letter ->
                val column = if (fromRight) field.maxLength - 1 - i else i
                scaled.drawText(letter, (column + HALF) * cell * UNITS, baseline, paint)
            }
        }
    }

    /** A framed row of cells has its frame's line between them too, and a new look has to repeat it like the frame. */
    private fun drawCombLines(canvas: Canvas, look: FormLook, cell: Float, height: Float) {
        val border = look.widget.borderArgb ?: return
        if (look.widget.borderWidthPt <= 0f || look.widget.isUnderlined) return
        val paint = fill(border).apply { strokeWidth = look.widget.borderWidthPt }
        for (i in 1 until look.field.maxLength) canvas.drawLine(i * cell, 0f, i * cell, height, paint)
    }

    /** An open list: its options from the top, moved up when the chosen one would be out of sight. */
    private fun drawList(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        val field = look.field
        val inset = look.widget.inset
        val paint = paintFor(field)
        val size = field.style.sizePt.takeIf { it > 0f } ?: AUTO_TEXT_PT
        paint.textSize = size * UNITS
        val row = size * LINE_HEIGHT
        val rows = max(1, ((height - 2 * inset) / row).toInt())
        val chosen = look.value.split('\n').toSet()
        val firstChosen = field.options.indexOfFirst { it.value in chosen }
        val from = (firstChosen - rows + 1).coerceIn(0, max(0, field.options.size - rows))
        field.options.drop(from).take(rows).forEachIndexed { i, option ->
            val top = inset + i * row
            if (option.value in chosen) canvas.drawRect(inset, top, width - inset, top + row, fill(CHOSEN_ROW))
            val line = layout(option.label, paint, max(1f, width - 2 * inset) * UNITS, field.align, lines = 1)
            inUnits(canvas, inset, top) { line.draw(it) }
        }
    }

    /** Only for a box the file holds no drawing of; otherwise the form's own tick is used. */
    private fun drawMark(canvas: Canvas, look: FormLook, width: Float, height: Float) {
        if (look.value != look.widget.onState) return
        val side = min(width, height) * MARK_SHARE
        val left = (width - side) / 2
        val top = (height - side) / 2
        val paint = fill(look.field.style.argb)
        val dot = look.widget.mark == "l" || look.widget.mark.isEmpty() && look.field.type == FormFieldType.RADIO
        if (dot) {
            canvas.drawCircle(width / 2, height / 2, side * DOT_SHARE, paint)
            return
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = side * STROKE_SHARE
        paint.strokeCap = Paint.Cap.ROUND
        (if (look.widget.mark == "8") FormMark.CROSS else FormMark.TICK).strokes.forEach { (from, to) ->
            canvas.drawLine(left + from.x * side, top + from.y * side, left + to.x * side, top + to.y * side, paint)
        }
    }

    private fun layout(
        text: String,
        paint: TextPaint,
        width: Float,
        align: Int,
        lines: Int = Int.MAX_VALUE
    ): StaticLayout {
        val direction = TextDirectionHeuristics.FIRSTSTRONG_LTR
        val isRtl = direction.isRtl(text, 0, text.length)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, ceil(width).toInt().coerceAtLeast(1))
            .setTextDirection(direction)
            .setAlignment(
                when {
                    align == 1 -> Layout.Alignment.ALIGN_CENTER
                    // "Normal" is the side the text starts on; a right-aligned field keeps to the right in both.
                    align == 2 && !isRtl -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_NORMAL
                }
            )
            .setIncludePad(false)
            .setMaxLines(lines)
            .build()
    }

    /** Text is laid out [UNITS] times larger and scaled back: widths are whole numbers in a layout, and points are coarse. */
    private inline fun inUnits(canvas: Canvas, x: Float, y: Float, draw: (Canvas) -> Unit) =
        canvas.withTranslation(x, y) {
            scale(1 / UNITS, 1 / UNITS)
            draw(this)
        }

    private fun paintFor(field: FormField) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        val face = field.style.face
        typeface = typefaces.getOrPut(face.asset) {
            runCatching { Typeface.createFromAsset(context.assets, face.asset) }.getOrDefault(Typeface.DEFAULT)
        }
        if (face.isNarrow) textScaleX = NARROW_WIDTH
        color = field.style.argb
    }

    private fun fill(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb }

    private companion object {
        const val AUTO_TEXT_PT = 12f
        const val MIN_TEXT_PT = 4f
        const val PARAGRAPH_STEP_PT = 0.5f
        const val LINE_HEIGHT = 1.2f
        const val FIT_SLACK = 0.99f
        const val HALF = 0.5f

        // How far below the middle of its box Acrobat sets a line, as a share of its size.
        const val DROP = 0.371f
        const val BOLD_DROP = 0.388f

        /** Arial Narrow against Arial. */
        const val NARROW_WIDTH = 0.82f
        const val MARK_SHARE = 0.7f
        const val DOT_SHARE = 0.36f
        const val STROKE_SHARE = 0.14f
        const val CHOSEN_ROW = 0xFF99C1DA.toInt()
        val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
    }
}

/** The width the frame takes from each side. */
private val FormWidget.frame: Float get() = if (borderArgb == null) 0f else borderWidthPt

private val FormWidget.inset: Float get() = max(MIN_INSET_PT, 2 * frame)

private const val MIN_INSET_PT = 2f

/** Splits [text] into what a reader calls letters, so an accent stays with its letter. */
internal fun graphemes(text: String): List<String> {
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    return buildList {
        var start = breaks.first()
        var end = breaks.next()
        while (end != BreakIterator.DONE) {
            add(text.substring(start, end))
            start = end
            end = breaks.next()
        }
    }
}
