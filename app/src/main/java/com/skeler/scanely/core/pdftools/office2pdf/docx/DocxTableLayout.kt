/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.office2pdf.docx

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.withClip
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Something drawn whole inside a table cell: a paragraph or a nested table. */
internal interface CellItem {
    val height: Float

    fun draw(canvas: Canvas, left: Float, top: Float)

    /** The least of it that may stand alone at the foot of a page (a paragraph: its first line). */
    val leastHeight: Float get() = height

    /** It cut in two so the first part is at most [room] tall, or null when it can't be (a table, one line). */
    fun split(room: Float): Pair<CellItem, CellItem>? = null
}

internal class CellPlan(
    val cell: DocxCell,
    val column: Int,
    val left: Float,
    val right: Float,
    val items: List<CellItem>
)

internal class RowPlan(val height: Float, val cells: List<CellPlan>)

/**
 * Tables, one row at a time: a row is measured only when it is about to be placed, so a table of
 * thousands of rows never has more than one row of layouts alive. A vertically merged cell is
 * drawn as one shaded, unruled block; its content sits in its first row, which grows to fit it.
 */
internal class TableLayout(private val paragraphs: ParagraphFactory) {
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = BORDER_WIDTH
        color = Color.BLACK
    }
    private val fillPaint = Paint().apply { style = Paint.Style.FILL }

    /**
     * Column edges from the table's grid, filled in where the grid is missing and scaled to fit. A
     * right-to-left table's edges run from the right: its first column ends at the right margin.
     */
    fun columns(table: DocxTable, width: Float): FloatArray {
        val edges = leftToRight(table, width)
        if (!table.rtl) return edges
        return FloatArray(edges.size) { width - edges[it] }
    }

    private fun leftToRight(table: DocxTable, width: Float): FloatArray {
        val used = table.rows.maxOfOrNull { row -> row.cells.sumOf { it.span } } ?: 0
        val count = max(table.columns.size, used).coerceIn(1, MAX_COLUMNS)
        val widths = FloatArray(count) { (table.columns.getOrNull(it) ?: 0) / TWIPS_PER_POINT }
        val missing = widths.count { it <= 0f }
        if (missing > 0) {
            val share = ((width - widths.sum()) / missing).coerceAtLeast(MIN_COLUMN)
            for (index in widths.indices) if (widths[index] <= 0f) widths[index] = share
        }
        val scale = min(1f, width / widths.sum())
        val edges = FloatArray(count + 1)
        for (index in 0 until count) edges[index + 1] = edges[index] + widths[index] * scale
        return edges
    }

    fun row(table: DocxTable, row: DocxRow, edges: FloatArray, maxImageHeight: Float): RowPlan {
        val padding = padding(table)
        var column = 0
        val last = edges.size - 1
        val cells = row.cells.mapNotNull { cell ->
            val start = column
            column += cell.span
            if (start >= last) return@mapNotNull null
            val end = min(start + cell.span, last)
            val inner = (abs(edges[end] - edges[start]) - padding.first - padding.second).coerceAtLeast(MIN_INNER)
            val items = if (cell.merge == VerticalMerge.CONTINUE) {
                emptyList()
            } else {
                measure(cell.blocks, inner, maxImageHeight)
            }
            // Right to left, edges fall as columns go on: a cell runs from its last edge to its first.
            CellPlan(cell, start, min(edges[start], edges[end]), max(edges[start], edges[end]), items)
        }
        val content = cells.maxOfOrNull { cell -> cell.items.fold(0f) { sum, item -> sum + item.height } } ?: 0f
        val declared = row.heightTwips / TWIPS_PER_POINT
        val height = if (row.exactHeight && declared > 0f) {
            declared
        } else {
            max(content + 2 * CELL_PADDING_V, declared)
        }
        return RowPlan(height.coerceAtLeast(MIN_ROW), cells)
    }

    /**
     * Draws row [index] of [table] with its top at [top]; nothing below [clipBottom] is drawn.
     * [fills] carries each merged column's shading down from its first row.
     */
    fun drawRow(
        canvas: Canvas,
        table: DocxTable,
        index: Int,
        plan: RowPlan,
        origin: RowOrigin,
        fills: MutableMap<Int, Int?>
    ) {
        val bottom = min(origin.top + plan.height, origin.clipBottom)
        for (cellPlan in plan.cells) {
            val cell = cellPlan.cell
            val rect = RectF(origin.left + cellPlan.left, origin.top, origin.left + cellPlan.right, bottom)
            val continued = cell.merge == VerticalMerge.CONTINUE
            if (!continued) fills[cellPlan.column] = cell.fill
            fills[cellPlan.column]?.let { fill ->
                fillPaint.color = fill or OPAQUE
                canvas.drawRect(rect, fillPaint)
            }
            drawItems(canvas, rect, padding(table).first, cellPlan.items, cell.align)
            if (cell.bordered) drawBorders(canvas, rect, !continued, !continuesBelow(table, index, cellPlan.column))
        }
    }

    /** Left and right cell padding in points: the table's own margins, else Word's default. */
    private fun padding(table: DocxTable): Pair<Float, Float> = Pair(
        table.cellMarginLeft?.let { it / TWIPS_PER_POINT } ?: CELL_PADDING,
        table.cellMarginRight?.let { it / TWIPS_PER_POINT } ?: CELL_PADDING
    )

    /** A cell's items, from its top, or lower in a taller row as its vertical alignment asks. */
    private fun drawItems(canvas: Canvas, rect: RectF, left: Float, items: List<CellItem>, align: CellAlign) {
        if (items.isEmpty()) return
        val room = rect.height() - 2 * CELL_PADDING_V - items.sumOf { it.height.toDouble() }.toFloat()
        val drop = when (align) {
            CellAlign.TOP -> 0f
            CellAlign.CENTER -> room / 2f
            CellAlign.BOTTOM -> room
        }.coerceAtLeast(0f)
        canvas.withClip(rect) {
            var y = rect.top + CELL_PADDING_V + drop
            for (item in items) {
                item.draw(canvas, rect.left + left, y)
                y += item.height
            }
        }
    }

    private fun drawBorders(canvas: Canvas, rect: RectF, top: Boolean, bottom: Boolean) {
        canvas.drawLine(rect.left, rect.top, rect.left, rect.bottom, borderPaint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.bottom, borderPaint)
        if (top) canvas.drawLine(rect.left, rect.top, rect.right, rect.top, borderPaint)
        if (bottom) canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, borderPaint)
    }

    private fun continuesBelow(table: DocxTable, index: Int, column: Int): Boolean {
        val next = table.rows.getOrNull(index + 1) ?: return false
        var start = 0
        for (cell in next.cells) {
            if (start == column) return cell.merge == VerticalMerge.CONTINUE
            start += cell.span
            if (start > column) break
        }
        return false
    }

    /**
     * A cell's blocks. Contextual spacing ("don't add space between paragraphs of the same
     * style") is applied here as in the page flow; page breaks mean nothing inside a cell.
     */
    fun measure(blocks: List<DocxBlock>, width: Float, maxImageHeight: Float): List<CellItem> {
        val items = ArrayList<CellItem>()
        var previous: Pair<ParagraphStyle, ParagraphItem>? = null
        for (block in blocks) {
            when (block) {
                is DocxParagraph -> {
                    val item = paragraphItem(block, previous, width, maxImageHeight)
                    items += item
                    previous = block.style to item
                }
                is DocxTable -> {
                    items += NestedTable(block, width, maxImageHeight)
                    previous = null
                }
                DocxPageBreak -> Unit
            }
        }
        return items
    }

    private fun paragraphItem(
        paragraph: DocxParagraph,
        previous: Pair<ParagraphStyle, ParagraphItem>?,
        width: Float,
        maxImageHeight: Float
    ): ParagraphItem {
        val plans = paragraphs.build(paragraph, width, maxImageHeight)
        val style = paragraph.style
        val joined = previous != null && previous.first.styleId == style.styleId
        if (previous != null && joined && previous.first.contextualSpacing) previous.second.after = 0f
        val before = if (joined && style.contextualSpacing) 0f else plans.first().spaceBefore
        return ParagraphItem(plans, before, plans.last().spaceAfter)
    }

    private class ParagraphItem(
        private val plans: List<ParagraphPlan>,
        private val before: Float,
        var after: Float
    ) : CellItem {
        private val text = plans.fold(0f) { sum, plan -> sum + plan.textHeight }

        override val height: Float get() = before + text + after

        override val leastHeight: Float
            get() = plans.singleOrNull()?.takeIf { it.lineCount > 1 }?.let { before + it.lineHeight(0) } ?: height

        override fun draw(canvas: Canvas, left: Float, top: Float) {
            var y = top + before
            for (plan in plans) {
                plan.draw(canvas, left, y)
                y += plan.textHeight
            }
        }

        /** Lines up to [room] (its space before included) and the rest, which keeps its space after. */
        override fun split(room: Float): Pair<CellItem, CellItem>? {
            val plan = plans.singleOrNull() ?: return null
            var end = 0
            while (end < plan.lineCount && before + plan.height(0, end + 1) <= room) end++
            if (end == 0 || end >= plan.lineCount) return null
            return Lines(plan, 0, end, before, 0f) to Lines(plan, end, plan.lineCount, 0f, after)
        }
    }

    /** Lines [start] until [end] of a paragraph: one part of a paragraph cut over two pages. */
    private class Lines(
        private val plan: ParagraphPlan,
        private val start: Int,
        private val end: Int,
        private val before: Float,
        private val after: Float
    ) : CellItem {
        override val height: Float get() = before + plan.height(start, end) + after

        override fun draw(canvas: Canvas, left: Float, top: Float) = plan.draw(canvas, left, top + before, start, end)

        override fun split(room: Float): Pair<CellItem, CellItem>? {
            var cut = start
            while (cut < end && before + plan.height(start, cut + 1) <= room) cut++
            if (cut == start || cut >= end) return null
            return Lines(plan, start, cut, before, 0f) to Lines(plan, cut, end, 0f, after)
        }
    }

    /** A table inside a cell is small by nature, so it is measured and drawn whole. */
    private inner class NestedTable(
        private val table: DocxTable,
        width: Float,
        maxImageHeight: Float
    ) : CellItem {
        private val edges = columns(table, width)
        private val rows = table.rows.map { row(table, it, edges, maxImageHeight) }

        override val height: Float = rows.fold(0f) { sum, row -> sum + row.height }

        override fun draw(canvas: Canvas, left: Float, top: Float) {
            val fills = HashMap<Int, Int?>()
            var y = top
            rows.forEachIndexed { index, plan ->
                drawRow(canvas, table, index, plan, RowOrigin(left, y, Float.MAX_VALUE), fills)
                y += plan.height
            }
        }
    }

    private companion object {
        const val MAX_COLUMNS = 256
        const val MIN_COLUMN = 18f
        const val MIN_INNER = 6f
        const val MIN_ROW = 4f

        /** Word's default cell margins: 0.075" left and right, none above and below. */
        const val CELL_PADDING = 5.4f
        const val CELL_PADDING_V = 0f
        const val BORDER_WIDTH = 0.5f
        const val OPAQUE = -0x1000000
    }
}

/** Where a row goes on the page: its left edge, its top, and the page's lowest drawable point. */
internal class RowOrigin(val left: Float, val top: Float, val clipBottom: Float)
