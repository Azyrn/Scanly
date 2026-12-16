/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdftools.pdf2office.exact.CellMerge
import com.skeler.scanely.core.pdftools.pdf2office.exact.ListLabel
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A list item's place in its list: [depth] 0 is the outermost list, [number] its counter in an
 * [ordered] list, [opens] when it starts a new list at its depth (the first item, or a change between
 * bullets and numbers).
 */
internal class ListPos(val depth: Int, val ordered: Boolean, val number: Int, val opens: Boolean, val format: String?)

/** List nesting from where markers start: a marker further in is a level deeper. Both writers read it. */
internal object MdLists {

    private class Level(val markerStart: Float, val ordered: Boolean, var label: ListLabel?, var next: Int)

    @Suppress("CyclomaticComplexMethod")
    fun positions(blocks: List<MdBlock>, headings: Map<MdBlock, Int>): Map<MdBlock.Item, ListPos> {
        val out = HashMap<MdBlock.Item, ListPos>()
        val levels = ArrayList<Level>()
        for (block in blocks) {
            if (block !is MdBlock.Item || block in headings) {
                // A picture left out of the text does not end a list.
                if (!(block is MdBlock.Image && block.image.path == null)) levels.clear()
                continue
            }
            val tol = maxOf(ALIGN_PT, block.lines.first().sizePt * ALIGN_EM)
            while (levels.isNotEmpty() && levels.last().markerStart > block.markerStart + tol) levels.removeAt(
                levels.size - 1
            )
            val previous = levels.lastOrNull()?.takeIf { abs(it.markerStart - block.markerStart) <= tol }
            val label = ListLabel.parse(block.marker, previous?.label)
            val ordered = label != null && label.format != ListLabel.BULLET
            val opens = previous == null || previous.ordered != ordered
            val level = if (!opens) {
                previous
            } else {
                if (previous != null) levels.removeAt(levels.size - 1)
                Level(block.markerStart, ordered, null, label?.value ?: 1).also { levels += it }
            }
            val number = if (level.label == null) label?.value ?: 1 else level.next
            level.label = label
            level.next = number + 1
            out[block] = ListPos(levels.size - 1, ordered, number, opens, label?.format)
        }
        return out
    }

    private const val ALIGN_PT = 2f
    private const val ALIGN_EM = 0.4f
}

/** A code block's lines as text: each span at its column on a monospaced grid, blank lines kept. */
internal object MdCode {
    fun lines(block: MdBlock.Code): List<String> {
        val left = block.lines.minOf { it.left }
        val widths = block.lines.flatMap {
            it.spans
        }.filter { it.text.isNotEmpty() }.map { (it.x1 - it.x0) / it.text.length }.sorted()
        val cw = widths.getOrNull(widths.size / 2)?.takeIf { it > 0f } ?: (block.lines.first().sizePt * MONO_ADVANCE)
        val out = ArrayList<String>()
        block.lines.forEachIndexed { i, line ->
            repeat(block.blanks[i]) { out += "" }
            out += line(line, left, cw)
        }
        return out
    }

    private fun line(line: MdLine, left: Float, cw: Float): String {
        val sb = StringBuilder()
        for (span in line.spans) {
            val column = ((span.x0 - left) / cw).roundToInt()
            when {
                column > sb.length -> sb.append(" ".repeat(column - sb.length))
                span.spaceBefore && sb.isNotEmpty() -> sb.append(' ')
            }
            sb.append(span.text)
        }
        return sb.toString()
    }

    private const val MONO_ADVANCE = 0.6f
}

/** [line] without bold: a heading or a table's header row is bold by how it is drawn, not for emphasis. */
internal fun unbold(line: MdLine): MdLine = MdLine(
    line.spans.map { MdSpan(it.text, false, it.italic, it.mono, it.link, it.spaceBefore, it.x0, it.x1, it.sizePt) },
    line.left, line.top, line.right, line.bottom, line.baseline, line.sizePt, line.rtl, line.rotated, line.mcid
)

/** A table's first row set all in bold, with a row below it: its header. */
internal fun boldHeader(table: MdTable): Boolean =
    table.rows.size > 1 && table.rows[0].all { cell -> cell.lines.isEmpty() || cell.lines.all { it.allBold } }

/** Plain text of a block, for anchors. */
internal fun plainText(block: MdBlock): String = when (block) {
    is MdBlock.Text -> block.lines.joinToString(" ") { it.text }
    is MdBlock.Item -> block.marker + " " + block.lines.joinToString(" ") { it.text }
    else -> ""
}

/** Cells that span columns or rows: the table needs HTML, which has colspan and rowspan. */
internal fun MdTable.spans(): Boolean = rows.any { row -> row.any { it.colSpan > 1 || it.merge != CellMerge.NONE } }

/**
 * [table] as an HTML table, the first row as header cells; [cell] gives a cell's content as HTML.
 * A run of merged cells becomes one cell with its rowspan.
 */
@Suppress("CyclomaticComplexMethod")
internal fun htmlTable(table: MdTable, out: Appendable, rtl: Boolean, cell: (MdCell, Boolean) -> String) {
    out.append(if (rtl) "<table dir=\"rtl\">" else "<table>")
    table.rows.forEachIndexed { r, row ->
        out.append("\n<tr>")
        var column = 0
        for (c in row) {
            val here = column
            column += c.colSpan
            if (c.merge == CellMerge.CONTINUE) continue
            var rowSpan = 1
            if (c.merge == CellMerge.RESTART) {
                while (r + rowSpan < table.rows.size && cellAt(
                        table.rows[r + rowSpan],
                        here
                    )?.merge == CellMerge.CONTINUE
                    ) rowSpan++
            }
            val tag = if (r == 0) "th" else "td"
            out.append('<').append(tag)
            if (c.colSpan > 1) out.append(" colspan=\"").append(c.colSpan.toString()).append('"')
            if (rowSpan > 1) out.append(" rowspan=\"").append(rowSpan.toString()).append('"')
            out.append('>').append(cell(c, r == 0)).append("</").append(tag).append('>')
        }
        out.append("</tr>")
    }
    out.append("\n</table>")
}

private fun cellAt(row: List<MdCell>, column: Int): MdCell? {
    var at = 0
    for (cell in row) {
        if (at == column) return cell
        at += cell.colSpan
        if (at > column) return null
    }
    return null
}
