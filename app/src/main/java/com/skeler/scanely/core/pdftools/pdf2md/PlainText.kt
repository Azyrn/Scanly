/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdftools.pdf2office.exact.CellMerge

/**
 * A page's text line by line, in reading order. pdfium gives Arabic in the order a PDF happens to draw it,
 * which some writers do backwards, and with the wrong letters where Word's font tables are wrong; the
 * layout read here puts both right.
 */
object PlainText {

    fun of(page: MdPage): String {
        // keepUntagged: a page's header and footer are text too, and this copies all of it.
        val blocks = MdBlocks.page(0, page, keepUntagged = true).blocks
        return blocks.mapNotNull(::text).joinToString("\n").trim()
    }

    private fun text(block: MdBlock): String? = when (block) {
        is MdBlock.Text -> lines(block.lines)
        is MdBlock.Item -> block.marker + " " + lines(block.lines)
        is MdBlock.Code -> MdCode.lines(block).joinToString("\n")
        is MdBlock.Table -> block.table.rows.joinToString("\n") { row ->
            row.joinToString("\t") { cell ->
                if (cell.merge == CellMerge.CONTINUE) "" else cell.lines.joinToString(" ") { it.text }
            }
        }
        is MdBlock.Image -> null
    }

    private fun lines(lines: List<MdLine>): String = lines.joinToString("\n") { it.text }
}
