/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

/** What [MdWriter] and [HtmlWriter] both read: the document's blocks and the decisions taken on them. */
internal class MdDocument(
    val blocks: List<MdBlock>,
    val pages: List<MdPageBlocks>,
    val headings: Map<MdBlock, Int>,
    val lists: Map<MdBlock.Item, ListPos>,
    val anchors: MdAnchors,
    val inline: MdInline,
    val options: DocumentOptions
) {
    /** Calls [onPage] before the first block of each page (and for pages with none), then [onBlock]. */
    fun walk(onPage: (Int) -> Unit, onBlock: (MdBlock) -> Unit) {
        var page = -1
        for (block in blocks) {
            if (block.page != page) {
                for (p in page + 1..block.page) onPage(p)
                page = block.page
            }
            onBlock(block)
        }
        for (p in page + 1 until pages.size) onPage(p)
    }

    fun ocr(page: Int): Boolean = pages.getOrNull(page)?.ocr == true
}

/** Writes the document as Markdown: a blank line between blocks, list items nested by indent. */
internal class MdWriter(private val out: Appendable, private val doc: MdDocument) {
    /** The indent each open list level's items need: their parents' marker widths. */
    private val indents = ArrayList<Int>()
    private var first = true
    private var inList = false

    fun write() {
        doc.walk(::marker, ::write)
        if (!first) out.append('\n')
    }

    private fun marker(page: Int) {
        val ocr = doc.ocr(page)
        if (!ocr && !doc.options.pageMarkers) return
        endList()
        separate()
        out.append(if (ocr) "<!-- page ${page + 1}: OCR text, check it -->" else "<!-- page ${page + 1} -->")
    }

    private fun separate() {
        if (!first) out.append("\n\n")
        first = false
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun write(block: MdBlock) {
        val level = doc.headings[block]
        if (level != null) {
            endList()
            separate()
            val text = when (block) {
                is MdBlock.Item -> doc.inline.render(
                    listOf(block.markerLine).map { if (it.allBold) unbold(it) else it }
                )
                is MdBlock.Text -> doc.inline.render(
                    if (block.lines.all { it.allBold }) block.lines.map(::unbold) else block.lines
                )
                else -> ""
            }
            out.append("#".repeat(level)).append(' ').append(text.trimEnd('#', ' ').ifEmpty { text })
            return
        }
        when (block) {
            is MdBlock.Item -> item(block, doc.lists.getValue(block))
            is MdBlock.Text -> {
                endList()
                separate()
                out.append(doc.inline.render(block.lines))
            }
            is MdBlock.Code -> {
                endList()
                separate()
                code(block)
            }
            is MdBlock.Table -> {
                endList()
                separate()
                table(block.table)
            }
            is MdBlock.Image -> {
                val path = block.image.path ?: return
                endList()
                separate()
                out.append("![](").append(path).append(')')
            }
        }
    }

    private fun endList() {
        indents.clear()
        inList = false
    }

    @Suppress("CyclomaticComplexMethod")
    private fun item(block: MdBlock.Item, pos: ListPos) {
        // Bracketed reference labels are cited verbatim elsewhere in the document.
        if (pos.depth == 0 && block.marker.startsWith('[') && block.marker.endsWith(']')) {
            endList()
            separate()
            out.append(block.marker).append(' ').append(doc.inline.render(block.lines))
            return
        }
        while (indents.size > pos.depth + 1) indents.removeAt(indents.size - 1)
        val marker = if (pos.ordered) "${pos.number}. " else "- "
        // A list of another kind at the outermost level is a new list: a blank line keeps the two apart.
        if (inList && !(pos.opens && pos.depth == 0)) out.append('\n') else separate()
        inList = true
        val indent = if (pos.depth == 0) 0 else indents.getOrElse(pos.depth - 1) { 0 }
        out.append(" ".repeat(indent)).append(marker).append(doc.inline.render(block.lines))
        if (indents.size > pos.depth) indents[pos.depth] = indent + marker.length else indents += indent + marker.length
    }

    private fun code(block: MdBlock.Code) {
        val rows = MdCode.lines(block)
        val longest = rows.flatMap { Regex("`+").findAll(it).map { m -> m.value.length }.toList() }.maxOrNull() ?: 0
        val fence = "`".repeat(maxOf(FENCE, longest + 1))
        out.append(fence).append('\n')
        rows.forEach { out.append(it).append('\n') }
        out.append(fence)
    }

    private fun table(table: MdTable) {
        if (table.spans()) {
            // No pipe-table form: Markdown keeps an HTML table as it is.
            htmlTable(
                table,
                out,
                rtl = false
            ) { cell, _ -> MdInline.escapeHtml(cell.lines.joinToString(" ") { it.text }) }
            return
        }
        val header = boldHeader(table)
        val rows = table.rows.mapIndexed { r, row ->
            val cells = row.map { cell ->
                val lines = if (r == 0 && header) cell.lines.map(::unbold) else cell.lines
                doc.inline.render(lines, table = true).trim()
            }
            cells + List(table.columns - cells.size) { "" }
        }
        rows.forEachIndexed { r, cells ->
            if (r > 0) out.append('\n')
            out.append("| ").append(cells.joinToString(" | ")).append(" |")
            if (r == 0) out.append('\n').append("|").append(" --- |".repeat(table.columns))
        }
    }

    private companion object {
        const val FENCE = 3
    }
}

/**
 * Writes the document as one self-contained HTML file: semantic elements only (h1-h6, p, ul/ol, pre,
 * table with colspan and rowspan, img), right-to-left blocks marked with dir and lang, a small reading
 * stylesheet. Layout-faithful HTML (pdf2htmlEX's absolutely placed lines) is what the PDF already is.
 */
internal class HtmlWriter(private val out: Appendable, private val doc: MdDocument, private val title: String) {
    /** The open lists, innermost last: true for ol. */
    private val open = ArrayList<Boolean>()

    fun write() {
        val rtl = doc.blocks.count { rtl(it) } * 2 > doc.blocks.size
        out.append("<!doctype html>\n<html").append(if (rtl) " dir=\"rtl\" lang=\"ar\"" else "").append(">\n<head>\n")
        out.append(
            "<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
        )
        out.append(
            "<title>"
        ).append(MdInline.escapeHtml(title)).append("</title>\n<style>").append(CSS).append("</style>\n")
        out.append("</head>\n<body>\n")
        doc.walk(::marker, ::write)
        closeLists(0)
        out.append("</body>\n</html>\n")
    }

    private fun marker(page: Int) {
        val ocr = doc.ocr(page)
        if (!ocr && !doc.options.pageMarkers) return
        closeLists(0)
        out.append(if (ocr) "<!-- page ${page + 1}: OCR text, check it -->\n" else "<!-- page ${page + 1} -->\n")
    }

    private fun rtl(block: MdBlock): Boolean = when (block) {
        is MdBlock.Text -> block.lines.first().rtl
        is MdBlock.Item -> block.lines.first().rtl
        else -> false
    }

    private fun dir(block: MdBlock): String = if (rtl(block)) " dir=\"rtl\" lang=\"ar\"" else ""

    private fun ocrClass(block: MdBlock): String = if (doc.ocr(block.page)) " class=\"ocr\"" else ""

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun write(block: MdBlock) {
        val level = doc.headings[block]
        if (level != null) {
            closeLists(0)
            val lines = when (block) {
                is MdBlock.Item -> listOf(block.markerLine)
                is MdBlock.Text -> block.lines
                else -> emptyList()
            }
            val id = doc.anchors.slugOf(block)?.let { " id=\"${MdInline.escapeHtml(it)}\"" }.orEmpty()
            out.append("<h").append(level.toString()).append(id).append(dir(block)).append('>')
            out.append(doc.inline.html(lines, bold = !lines.all { it.allBold }))
            out.append("</h").append(level.toString()).append(">\n")
            return
        }
        when (block) {
            is MdBlock.Item -> item(block, doc.lists.getValue(block))
            is MdBlock.Text -> {
                closeLists(0)
                out.append("<p").append(dir(block)).append(ocrClass(block)).append('>')
                out.append(doc.inline.html(block.lines)).append("</p>\n")
            }
            is MdBlock.Code -> {
                closeLists(0)
                out.append(
                    "<pre><code>"
                ).append(MdInline.escapeHtml(MdCode.lines(block).joinToString("\n"))).append("</code></pre>\n")
            }
            is MdBlock.Table -> {
                closeLists(0)
                val table = block.table
                val header = boldHeader(table)
                val rtl = table.rows.flatten().flatMap {
                    it.lines
                }.count { it.rtl } * 2 > table.rows.flatten().flatMap { it.lines }.size
                htmlTable(table, out, rtl) { cell, first -> doc.inline.html(cell.lines, bold = !(first && header)) }
                out.append('\n')
            }
            is MdBlock.Image -> {
                val path = block.image.path ?: return
                closeLists(0)
                out.append("<figure><img src=\"").append(MdInline.escapeHtml(path)).append("\" alt=\"\"></figure>\n")
            }
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun item(block: MdBlock.Item, pos: ListPos) {
        closeLists(pos.depth + 1)
        if (open.size == pos.depth + 1 && pos.opens) closeLists(pos.depth)
        if (open.size == pos.depth + 1) out.append("</li>\n")
        while (open.size <= pos.depth) {
            val ordered = if (open.size == pos.depth) pos.ordered else false
            val start = if (ordered && pos.number != 1) " start=\"${pos.number}\"" else ""
            val type = HTML_TYPES[pos.format]?.takeIf { ordered }?.let { " type=\"$it\"" }.orEmpty()
            out.append(if (ordered) "<ol$type$start${dir(block)}>\n" else "<ul${dir(block)}>\n")
            open += ordered
        }
        out.append("<li>").append(doc.inline.html(block.lines))
    }

    /** Closes open lists until [depth] remain. */
    private fun closeLists(depth: Int) {
        while (open.size > depth) {
            out.append("</li>\n").append(if (open.removeAt(open.size - 1)) "</ol>\n" else "</ul>\n")
        }
    }

    private companion object {
        /** ListLabel formats as HTML's ol type: Markdown has only numbers, HTML keeps letters and Roman numerals. */
        val HTML_TYPES = mapOf("lowerLetter" to "a", "upperLetter" to "A", "lowerRoman" to "i", "upperRoman" to "I")
        const val CSS = "body{font-family:system-ui,sans-serif;line-height:1.5;max-width:46em;" +
            "margin:2em auto;padding:0 1em}" +
            "table{border-collapse:collapse}th,td{border:1px solid #999;padding:.25em .5em;vertical-align:top}" +
            "pre{background:#f4f4f4;padding:.6em;overflow-x:auto}img{max-width:100%}" +
            ".ocr{border-inline-start:3px dashed #c90;padding-inline-start:.5em}"
    }
}
