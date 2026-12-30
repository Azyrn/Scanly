/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.LineStyle
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.ShapeKind
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Page geometry in PDF points, which is the unit every [PdfEdit.Marking] is stored in. */
data class PageGeometry(val widthPt: Float, val heightPt: Float)

/**
 * Renders staged markings into a transparent PDF that lines up 1:1 with the document, ready for
 * `qpdf --overlay`.
 *
 * Stamping rather than rewriting content streams keeps the original text, vectors and any existing
 * signature byte-for-byte intact. Android's PdfDocument canvas is already top-left origin, so
 * nothing is flipped here, and it embeds whatever Typeface it draws with.
 */
@Singleton
class OverlayComposer @Inject constructor(
    private val pageText: PageText,
    private val stampPress: StampPress
) {

    /**
     * Emits one page per entry in [pages] — blank where there are no markings — so overlay page N
     * always maps to document page N.
     *
     * [stampBitmaps] resolves [PdfEdit.Stamp.imageId] to the signature or image being placed.
     * Returns null when nothing would be drawn, letting the caller skip the overlay pass entirely.
     */
    suspend fun compose(
        pages: List<PageGeometry>,
        markings: Map<Int, List<PdfEdit.Marking>>,
        stampBitmaps: Map<String, Bitmap>,
        output: File
    ): File? = withContext(Dispatchers.Default) {
        if (markings.values.all { it.isEmpty() }) return@withContext null

        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, geometry ->
                val width = geometry.widthPt.toInt().coerceAtLeast(1)
                val height = geometry.heightPt.toInt().coerceAtLeast(1)
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
                page.canvas.fillLater(geometry, width, height)
                markings[index]?.forEach { draw(page.canvas, it, stampBitmaps) }
                document.finishPage(page)
            }
            output.outputStream().use { document.writeTo(it) }
            output
        } finally {
            document.close()
        }
    }

    /**
     * Pages here are whole points wide and the document's are not. `Qpdf.nativeStamp` fits this page into that
     * one and centres it, so what is drawn is moved the other way first, to end up exactly where it was placed.
     */
    private fun Canvas.fillLater(page: PageGeometry, width: Int, height: Int) {
        val fit = min(page.widthPt / width, page.heightPt / height)
        scale(1 / fit, 1 / fit)
        translate(-(page.widthPt - width * fit) / 2, -(page.heightPt - height * fit) / 2)
    }

    private fun draw(
        canvas: Canvas,
        marking: PdfEdit.Marking,
        stampBitmaps: Map<String, Bitmap>
    ) {
        when (marking) {
            is PdfEdit.Ink -> drawInk(canvas, marking)
            is PdfEdit.Highlight -> drawHighlight(canvas, marking)
            is PdfEdit.Underline -> drawUnderline(canvas, marking)
            is PdfEdit.TextBox -> pageText.draw(canvas, marking.placed())
            is PdfEdit.ReplaceText -> {
                canvas.drawRect(marking.cover.toAndroid(), fill(marking.coverColor))
                pageText.draw(canvas, marking.placed())
            }
            is PdfEdit.Stamp -> stampPress.draw(canvas, marking, stampBitmaps[marking.imageId])
            is PdfEdit.Shape -> drawShape(canvas, marking)
            is PdfEdit.PaperAnswer -> drawAnswer(canvas, marking, stampBitmaps)
        }
    }

    private fun drawAnswer(canvas: Canvas, answer: PdfEdit.PaperAnswer, stampBitmaps: Map<String, Bitmap>) =
        answer.marks.forEach { draw(canvas, it, stampBitmaps) }

    private fun drawInk(canvas: Canvas, ink: PdfEdit.Ink) = ink.strokes.forEach { drawStroke(canvas, it) }

    private fun drawStroke(canvas: Canvas, stroke: InkStroke) {
        if (stroke.points.isEmpty()) return

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = stroke.widthPt
            color = stroke.color.toArgb()
            if (stroke.translucent) alpha = HIGHLIGHTER_ALPHA
        }

        // Quadratic midpoint smoothing: raw touch samples are visibly faceted at print resolution
        // even though they look fine on screen.
        val path = Path().apply {
            val first = stroke.points.first()
            moveTo(first.x, first.y)
            for (i in 1 until stroke.points.size) {
                val previous = stroke.points[i - 1]
                val current = stroke.points[i]
                quadTo(
                    previous.x,
                    previous.y,
                    (previous.x + current.x) / 2f,
                    (previous.y + current.y) / 2f
                )
            }
            stroke.points.last().let { lineTo(it.x, it.y) }
        }
        canvas.drawPath(path, paint)
    }

    // Alpha rather than a multiply blend: PdfDocument's canvas does not translate Porter-Duff
    // modes into PDF blend operators, so a blend mode silently renders as opaque in some viewers.
    private fun drawHighlight(canvas: Canvas, marking: PdfEdit.Highlight) {
        val paint = fill(marking.color).apply { alpha = HIGHLIGHTER_ALPHA }
        marking.quads.forEach { canvas.drawRect(it.toAndroid(), paint) }
    }

    private fun drawUnderline(canvas: Canvas, marking: PdfEdit.Underline) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UNDERLINE_WEIGHT
            strokeCap = Paint.Cap.ROUND
            color = marking.color.toArgb()
        }
        marking.quads.forEach { quad ->
            val y = when (marking.style) {
                LineStyle.STRIKETHROUGH -> quad.top + quad.height / 2f
                else -> quad.bottom - UNDERLINE_DROP
            }
            if (marking.style == LineStyle.SQUIGGLY) {
                canvas.drawPath(squiggle(quad.left, quad.right, y), paint)
            } else {
                canvas.drawLine(quad.left, y, quad.right, y, paint)
            }
        }
    }

    private fun drawShape(canvas: Canvas, marking: PdfEdit.Shape) {
        val box = marking.box.toAndroid()
        marking.fillColor?.let { canvas.drawShapeBody(marking.kind, box, fill(it)) }

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = marking.strokeWidthPt
            strokeCap = Paint.Cap.ROUND
            color = marking.strokeColor.toArgb()
        }
        canvas.drawShapeBody(marking.kind, box, stroke)

        if (marking.kind == ShapeKind.ARROW) {
            canvas.drawPath(arrowHead(box), stroke.apply { style = Paint.Style.FILL })
        }
    }

    private fun Canvas.drawShapeBody(kind: ShapeKind, box: RectF, paint: Paint) {
        when (kind) {
            ShapeKind.RECTANGLE -> drawRect(box, paint)
            ShapeKind.ELLIPSE -> drawOval(box, paint)
            ShapeKind.LINE, ShapeKind.ARROW ->
                if (paint.style == Paint.Style.STROKE) {
                    drawLine(box.left, box.top, box.right, box.bottom, paint)
                }
        }
    }

    private fun arrowHead(box: RectF): Path {
        val angle = atan2(box.bottom - box.top, box.right - box.left)
        val spread = Math.toRadians(ARROW_SPREAD_DEGREES).toFloat()
        return Path().apply {
            moveTo(box.right, box.bottom)
            lineTo(
                box.right - ARROW_HEAD_LENGTH * cos(angle - spread),
                box.bottom - ARROW_HEAD_LENGTH * sin(angle - spread)
            )
            lineTo(
                box.right - ARROW_HEAD_LENGTH * cos(angle + spread),
                box.bottom - ARROW_HEAD_LENGTH * sin(angle + spread)
            )
            close()
        }
    }

    private fun Rect.toAndroid() = RectF(left, top, right, bottom)

    private companion object {
        const val HIGHLIGHTER_ALPHA = 90
        const val UNDERLINE_WEIGHT = 1.2f
        const val UNDERLINE_DROP = 1.5f
        const val ARROW_HEAD_LENGTH = 9f
        const val ARROW_SPREAD_DEGREES = 26.0
    }
}

private fun squiggle(left: Float, right: Float, y: Float): Path = Path().apply {
    moveTo(left, y)
    var x = left
    var up = true
    while (x < right) {
        val next = (x + SQUIGGLE_PERIOD).coerceAtMost(right)
        quadTo(
            (x + next) / 2f,
            if (up) y - SQUIGGLE_AMPLITUDE else y + SQUIGGLE_AMPLITUDE,
            next,
            y
        )
        x = next
        up = !up
    }
}

private fun fill(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    this.color = color.toArgb()
}

private const val SQUIGGLE_PERIOD = 4f
private const val SQUIGGLE_AMPLITUDE = 1.5f
