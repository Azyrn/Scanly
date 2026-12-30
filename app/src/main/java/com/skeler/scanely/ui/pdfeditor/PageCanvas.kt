/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.ui.pdfeditor

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import com.skeler.scanely.core.pdfeditor.engine.PageText
import com.skeler.scanely.core.pdfeditor.engine.PlacedText
import com.skeler.scanely.core.pdfeditor.engine.placed
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.LineStyle
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.pdfeditor.model.ShapeKind
import com.skeler.scanely.core.pdfeditor.stamp.StampPress
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

inline fun DrawScope.withPage(projection: PageProjection, block: DrawScope.() -> Unit) {
    withTransform({ with(projection) { applyPageTransform() } }, block)
}

/** What markings are drawn with: the same classes that write them into the file. */
class PagePainter(val text: PageText, val stamps: StampPress, val pictureOf: (String) -> Bitmap?)

@Composable
fun rememberPagePainter(pictureOf: (String) -> Bitmap?): PagePainter {
    val context = LocalContext.current.applicationContext
    val stamps = rememberStampPress()
    return remember(context, stamps, pictureOf) { PagePainter(PageText(context), stamps, pictureOf) }
}

/** Draws a page's picture over exactly its own size, which is rarely whole points. */
fun DrawScope.drawPagePicture(picture: Bitmap, widthPt: Float, heightPt: Float) = drawIntoCanvas {
    it.nativeCanvas.drawBitmap(picture, null, RectF(0f, 0f, widthPt, heightPt), PAGE_PAINT)
}

/**
 * Draws one staged marking exactly as `OverlayComposer` will write it, so the preview is the
 * result rather than an impression of it. [scale] is how many pixels a point of the page takes.
 */
fun DrawScope.drawMarking(marking: PdfEdit.Marking, painter: PagePainter, scale: Float) {
    when (marking) {
        is PdfEdit.Ink -> drawInk(marking)
        is PdfEdit.Highlight -> drawHighlight(marking)
        is PdfEdit.Underline -> drawUnderlines(marking)
        is PdfEdit.TextBox -> drawPageText(marking.placed(), painter)
        is PdfEdit.ReplaceText -> {
            drawRect(marking.coverColor, marking.cover.topLeft, marking.cover.size)
            drawPageText(marking.placed(), painter)
        }
        is PdfEdit.Stamp -> drawIntoCanvas {
            painter.stamps.draw(it.nativeCanvas, marking, painter.pictureOf(marking.imageId), scale)
        }
        is PdfEdit.Shape -> drawPageShape(marking)
        is PdfEdit.PaperAnswer -> drawAnswer(marking, painter, scale)
    }
}

private fun DrawScope.drawAnswer(answer: PdfEdit.PaperAnswer, painter: PagePainter, scale: Float) =
    answer.marks.forEach { drawMarking(it, painter, scale) }

private fun DrawScope.drawPageText(placed: PlacedText, painter: PagePainter) =
    drawIntoCanvas { painter.text.draw(it.nativeCanvas, placed) }

private fun DrawScope.drawUnderlines(marking: PdfEdit.Underline) =
    marking.quads.forEach { drawUnderline(it, marking) }

private fun DrawScope.drawInk(marking: PdfEdit.Ink) = marking.strokes.forEach { drawInkStroke(it) }

private fun DrawScope.drawHighlight(marking: PdfEdit.Highlight) = marking.quads.forEach {
    drawRect(
        color = marking.color.copy(alpha = HIGHLIGHT_ALPHA),
        topLeft = it.topLeft,
        size = it.size
    )
}

fun DrawScope.drawInkStroke(stroke: InkStroke) {
    if (stroke.points.size < 2) return
    drawPath(
        path = smoothPath(stroke.points),
        color = stroke.color.copy(
            alpha = if (stroke.translucent) HIGHLIGHT_ALPHA else stroke.color.alpha
        ),
        style = Stroke(
            width = stroke.widthPt,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

fun smoothPath(points: List<Offset>): Path = Path().apply {
    moveTo(points.first().x, points.first().y)
    for (i in 1 until points.size) {
        val previous = points[i - 1]
        val current = points[i]
        quadraticTo(
            previous.x,
            previous.y,
            (previous.x + current.x) / 2f,
            (previous.y + current.y) / 2f
        )
    }
    lineTo(points.last().x, points.last().y)
}

private fun DrawScope.drawUnderline(quad: Rect, marking: PdfEdit.Underline) {
    val y = when (marking.style) {
        LineStyle.STRIKETHROUGH -> quad.top + quad.height / 2f
        else -> quad.bottom - UNDERLINE_DROP_PT
    }
    if (marking.style == LineStyle.SQUIGGLY) {
        drawPath(
            path = squigglePath(quad.left, quad.right, y),
            color = marking.color,
            style = Stroke(width = UNDERLINE_WEIGHT_PT, cap = StrokeCap.Round)
        )
    } else {
        drawLine(
            color = marking.color,
            start = Offset(quad.left, y),
            end = Offset(quad.right, y),
            strokeWidth = UNDERLINE_WEIGHT_PT,
            cap = StrokeCap.Round
        )
    }
}

private fun squigglePath(left: Float, right: Float, y: Float): Path = Path().apply {
    moveTo(left, y)
    var x = left
    var up = true
    while (x < right) {
        val next = min(x + SQUIGGLE_PERIOD_PT, right)
        quadraticTo(
            (x + next) / 2f,
            if (up) y - SQUIGGLE_AMPLITUDE_PT else y + SQUIGGLE_AMPLITUDE_PT,
            next,
            y
        )
        x = next
        up = !up
    }
}

private fun DrawScope.drawPageShape(marking: PdfEdit.Shape) {
    val box = marking.box
    val stroke = Stroke(width = marking.strokeWidthPt, cap = StrokeCap.Round)
    when (marking.kind) {
        ShapeKind.RECTANGLE -> {
            marking.fillColor?.let { drawRect(it, box.topLeft, box.size) }
            drawRect(marking.strokeColor, box.topLeft, box.size, style = stroke)
        }
        ShapeKind.ELLIPSE -> {
            marking.fillColor?.let { drawOval(it, box.topLeft, box.size) }
            drawOval(marking.strokeColor, box.topLeft, box.size, style = stroke)
        }
        ShapeKind.LINE, ShapeKind.ARROW -> {
            drawLine(
                color = marking.strokeColor,
                start = box.topLeft,
                end = Offset(box.right, box.bottom),
                strokeWidth = marking.strokeWidthPt,
                cap = StrokeCap.Round
            )
            if (marking.kind == ShapeKind.ARROW) {
                drawPath(arrowHead(box), marking.strokeColor)
            }
        }
    }
}

private fun arrowHead(box: Rect): Path {
    val angle = atan2(box.bottom - box.top, box.right - box.left)
    val spread = Math.toRadians(ARROW_SPREAD_DEGREES).toFloat()
    return Path().apply {
        moveTo(box.right, box.bottom)
        lineTo(
            box.right - ARROW_HEAD_PT * cos(angle - spread),
            box.bottom - ARROW_HEAD_PT * sin(angle - spread)
        )
        lineTo(
            box.right - ARROW_HEAD_PT * cos(angle + spread),
            box.bottom - ARROW_HEAD_PT * sin(angle + spread)
        )
        close()
    }
}

private val PAGE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
private const val HIGHLIGHT_ALPHA = 0.35f
private const val UNDERLINE_WEIGHT_PT = 1.2f
private const val UNDERLINE_DROP_PT = 1.5f
private const val SQUIGGLE_PERIOD_PT = 4f
private const val SQUIGGLE_AMPLITUDE_PT = 1.5f
private const val ARROW_HEAD_PT = 9f
private const val ARROW_SPREAD_DEGREES = 26.0
