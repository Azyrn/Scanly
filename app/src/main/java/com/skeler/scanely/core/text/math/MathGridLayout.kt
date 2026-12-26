package com.skeler.scanely.core.text.math

import kotlin.math.max

/** Rows and columns: matrices, cases, and equations under one another with their signs in line. */
internal class MathGridLayout(private val layout: MathLayout) {

    fun box(node: MathNode.Grid, style: MathStyle): MathBox {
        val form = node.form
        val inner = style(form.kind, style)
        val size = inner.scale
        val cells = node.rows.map { row -> row.map { layout.box(it, inner) } }
        val columns = cells.maxOfOrNull { it.size } ?: return MathBox.EMPTY
        val widths = (0 until columns).map { column -> cells.maxOf { it.getOrNull(column)?.width ?: 0f } }
        val lefts = lefts(widths, form, size)
        val side = if (form.kind == GridKind.MATRIX) SIDE else 0f
        val width = lefts.last() + widths.last() + (if (columns in form.bars) BAR_GAP else side) * size

        val lines = lines(cells, form.kind, size)
        val parts = mutableListOf<MathBox.Placed>()
        cells.forEachIndexed { row, boxes ->
            boxes.forEachIndexed { column, box ->
                val free = widths[column] - box.width
                val shift = when (form.align(column)) {
                    'l' -> 0f
                    'r' -> free
                    else -> free / 2
                }
                parts += box.at(lefts[column] + shift, lines.baselines[row])
            }
        }
        parts += rules(form, lines, lefts, width, size)
        // The whole stands with its middle where a fraction's line is.
        val down = -lines.height / 2 - MathRules.AXIS * style.scale
        val placed = parts.map { it.box.at(it.x, it.y + down) }
        val room = MathBox(width, -down, lines.height + down)
        return MathBox.of(placed + room.at(0f), width)
    }

    private fun style(kind: GridKind, style: MathStyle): MathStyle = when (kind) {
        GridKind.LINES -> if (style.isScript) style else style.copy(level = 0)
        GridKind.SMALL -> if (style.isScript) style else style.copy(level = 2)
        else -> if (style.isDisplay) style.copy(level = 1) else style
    }

    private fun lefts(widths: List<Float>, form: GridForm, size: Float): List<Float> {
        var x = when {
            0 in form.bars -> BAR_GAP * size
            form.kind == GridKind.MATRIX -> SIDE * size
            else -> 0f
        }
        return widths.mapIndexed { column, width ->
            x.also { x += width + gapAfter(column, form) * size }
        }
    }

    private fun gapAfter(column: Int, form: GridForm): Float = when {
        form.kind == GridKind.SMALL -> SMALL_GAP
        form.kind != GridKind.LINES -> COLUMN_GAP
        // Right and left halves of one equation touch; the next equation on the line stands apart.
        form.columns.isEmpty() -> if (column % 2 == 0) 0f else EQUATION_GAP
        else -> SIGN_GAP
    }

    private class Lines(val baselines: List<Float>, val tops: List<Float>, val height: Float)

    private fun lines(cells: List<List<MathBox>>, kind: GridKind, size: Float): Lines {
        val gap = (if (kind == GridKind.LINES) LINE_GAP else 0f) * size
        val baselines = mutableListOf<Float>()
        val tops = mutableListOf<Float>()
        var y = 0f
        cells.forEachIndexed { row, boxes ->
            tops += y
            if (row > 0) y += gap
            // A tall cell keeps clear of the ones above it.
            y += max(LINE_TOP * size, (boxes.maxOfOrNull { it.ascent } ?: 0f) + CELL_CLEAR * size)
            baselines += y
            y += max(LINE_BOTTOM * size, (boxes.maxOfOrNull { it.descent } ?: 0f) + CELL_CLEAR * size)
        }
        return Lines(baselines, tops + y, y)
    }

    private fun rules(form: GridForm, lines: Lines, lefts: List<Float>, width: Float, size: Float) =
        form.rules.filter { it < lines.tops.size }.map { row ->
            MathBox.rule(width, THIN * size).at(0f, lines.tops[row])
        } + form.bars.map { column ->
            val x = lefts.getOrNull(column)?.let { it - (if (column == 0) BAR_GAP else COLUMN_GAP / 2) * size } ?: width
            MathBox.rule(THIN * size, lines.height).at(x, lines.height)
        }

    private companion object {
        const val COLUMN_GAP = 1f
        const val SMALL_GAP = 0.4f
        const val SIGN_GAP = 0.28f
        const val EQUATION_GAP = 2f
        const val BAR_GAP = 0.5f

        /** Keeps a matrix off its brackets. */
        const val SIDE = 0.1f
        const val LINE_TOP = 0.84f
        const val LINE_BOTTOM = 0.36f
        const val LINE_GAP = 0.3f
        const val CELL_CLEAR = 0.08f
        const val THIN = 0.05f
    }
}
