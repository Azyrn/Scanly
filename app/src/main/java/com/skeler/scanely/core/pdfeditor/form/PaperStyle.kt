/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdfeditor.form

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.skeler.scanely.core.pdfeditor.model.InkStroke
import com.skeler.scanely.core.pdfeditor.model.OfficialFont
import com.skeler.scanely.core.pdfeditor.model.PdfEdit
import com.skeler.scanely.core.text.readsRightToLeft
import kotlin.math.tan

/** How answers are written on a printed form; [widthOf] measures a text in [font] at a size, in points. */
data class PaperStyle(
    val font: OfficialFont,
    val sizePt: Float,
    val color: Color,
    /** Whether the form is read from the right, so that a number too starts at that end of its line. */
    val isRightToLeft: Boolean = false,
    val widthOf: (text: String, sizePt: Float) -> Float
)

/** [text] typed into this field: on its line, or one character to a cell. Null when nothing is left to write. */
fun PaperField.written(pageIndex: Int, text: String, style: PaperStyle): PdfEdit.PaperAnswer? {
    if (text.isBlank()) return null
    val marks = if (isComb) {
        // One size for the whole number, though a scan gives every cell a slightly different height.
        val size = cells.minOf { it.asCell().lineOf(style.sizePt).sizePt }
        // The first letter of an Arabic word goes in the cell on the right; a number is always written from the left.
        val order = if (readsRightToLeft(text)) cells.reversed() else cells
        order.zip(text.toList()).filterNot { (_, char) -> char.isWhitespace() }.map { (cell, char) ->
            cell.asCell().character(pageIndex, char.toString(), size, style)
        }
    } else {
        listOf(cells.first().line(pageIndex, text, style))
    }
    return PdfEdit.PaperAnswer(pageIndex, this, text, marks)
}

/** This field marked with [mark], fitted to the square. */
fun PaperField.marked(pageIndex: Int, mark: FormMark, color: Color): PdfEdit.PaperAnswer {
    val side = box.width * MARK_SHARE
    val corner = box.center - Offset(side / 2f, side / 2f)
    val width = side * if (mark == FormMark.DOT) DOT_SHARE else STROKE_SHARE
    val strokes = mark.strokes.map { (from, to) ->
        InkStroke(listOf(corner + from * side, corner + to * side), color, width)
    }
    return PdfEdit.PaperAnswer(pageIndex, this, mark.name, listOf(PdfEdit.Ink(pageIndex, strokes)))
}

/** A place that is not printed as one: free text from [point] to the edge of the page it is read towards. */
fun freePlace(point: Offset, pageWidthPt: Float, sizePt: Float, isRightToLeft: Boolean = false): PaperField {
    val bottom = point.y + sizePt * (1 + LINE_DROP)
    val (left, right) = if (isRightToLeft) {
        minOf(0f, point.x - sizePt) to point.x
    } else {
        point.x to maxOf(pageWidthPt, point.x + sizePt)
    }
    val box = Rect(left, bottom - sizePt * FREE_HEIGHT, right, bottom)
    return PaperField(PaperSpot(box, isSquare = false))
}

/** Room for a mark of [sizePt] around [point]. */
fun freeSquare(point: Offset, sizePt: Float): PaperField {
    val side = sizePt / MARK_SHARE
    val corner = point - Offset(side / 2f, side / 2f)
    return PaperField(PaperSpot(Rect(corner, Size(side, side)), isSquare = true))
}

private fun PaperSpot.asCell() = copy(isSquare = false, isCell = true)

private fun PaperSpot.line(pageIndex: Int, text: String, style: PaperStyle): PdfEdit.TextBox {
    val sizePt = lineOf(style.sizePt).sizePt
    val spare = box.width - 2 * LINE_INSET_PT - style.widthOf(text, sizePt)
    // Text of a right-to-left script finds that end of the line by itself.
    val isMoved = style.isRightToLeft && !readsRightToLeft(text) && spare > 0f
    return textBox(pageIndex, text, LINE_INSET_PT + if (isMoved) spare else 0f, sizePt, style)
}

private fun PaperSpot.character(pageIndex: Int, text: String, sizePt: Float, style: PaperStyle): PdfEdit.TextBox {
    return textBox(pageIndex, text, (box.width - style.widthOf(text, sizePt)) / 2, sizePt, style)
}

private fun PaperSpot.textBox(
    pageIndex: Int,
    text: String,
    inset: Float,
    sizePt: Float,
    style: PaperStyle
): PdfEdit.TextBox {
    val left = box.left + inset
    val climb = inset * tan(Math.toRadians(tiltDegrees.toDouble())).toFloat()
    val line = PaperLine(sizePt, lineOf(sizePt).baselinePt + climb)
    return PdfEdit.TextBox(
        pageIndex = pageIndex,
        box = Rect(
            left,
            line.baselinePt - line.sizePt,
            // A wide letter in a narrow cell may touch its sides, but must not be cut or shrunk for that.
            maxOf(box.right, left + style.widthOf(text, line.sizePt).coerceAtMost(line.sizePt)),
            line.baselinePt + line.sizePt * LINE_DROP
        ),
        text = text,
        font = style.font,
        sizePt = line.sizePt,
        color = style.color,
        baselinePt = line.baselinePt,
        tiltDegrees = tiltDegrees,
        isOneLine = true
    )
}

// Marks and text on paper, as shares of the square's side and of the text size.
private const val MARK_SHARE = 0.8f
private const val STROKE_SHARE = 0.12f
private const val DOT_SHARE = 0.6f
private const val LINE_DROP = 0.25f
private const val LINE_INSET_PT = 2f
private const val FREE_HEIGHT = 1.4f
