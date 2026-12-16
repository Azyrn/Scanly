/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumBookmark
import com.skeler.scanely.core.pdfeditor.engine.PdfiumPage
import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactLayout
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactPageLayout
import kotlin.math.abs

/** What [DocumentConverter.finish] writes. */
enum class DocumentFormat { MARKDOWN, HTML }

/**
 * PDF pages to one document model, written as Markdown or as semantic HTML. Pure Kotlin on pdfium's per-character data, so the phone and
 * tools/hostconv run the same code: [add] reads each page into blocks in reading order ([MdBlocks]);
 * [finish] takes the decisions only the whole document can (running headers and footers, the body
 * size and so the headings, paragraphs and tables that run over a page break, list nesting) and
 * writes the text.
 *
 * Pages are kept as blocks of text until [finish]: a page's share of the output, not its characters.
 */
class DocumentConverter(
    private val outline: List<PdfiumBookmark> = emptyList(),
    private val options: DocumentOptions = DocumentOptions()
) {
    private val pages = ArrayList<MdPageBlocks>()
    private var firstTaggedPage: MdPage? = null

    /** Pages whose text came from OCR, which the output marks. */
    val ocrPages: Int get() = pages.count { it.ocr }

    /** Pages with nothing written: no text, no table, no exported picture. */
    val emptyPages: Int
        get() = pages.count { page -> page.blocks.none { it !is MdBlock.Image || it.image.path != null } }

    fun add(page: MdPage) {
        // An untagged margin can be a single-page invoice's only payment instruction.
        firstTaggedPage?.let { pages[0] = MdBlocks.page(0, it) }
        firstTaggedPage = page.takeIf { pages.isEmpty() && it.layout.tags != null }
        pages += MdBlocks.page(pages.size, page, keepUntagged = firstTaggedPage != null)
    }

    /** Writes the document as [format]; [title] names an HTML document. Call once, after the last [add]. */
    fun finish(out: Appendable, format: DocumentFormat = DocumentFormat.MARKDOWN, title: String = "") {
        firstTaggedPage = null
        MdFurniture.remove(pages, options.removeEdgeText)
        val blocks = MdJoins.join(pages)
        val body = MdHeadings.body(blocks)
        val headings = MdHeadings(body, outline, pages).levels(blocks)
        val vocabulary = HashSet<String>()
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Text -> MdInline.words(block.lines, vocabulary)
                is MdBlock.Item -> MdInline.words(block.lines, vocabulary)
                else -> Unit
            }
        }
        val anchors = MdAnchors(headings, pages)
        blocks.forEach { block -> if (block in headings) anchors.register(block, plainText(block)) }
        val doc = MdDocument(
            blocks,
            pages,
            headings,
            MdLists.positions(blocks, headings),
            anchors,
            MdInline(vocabulary, anchors::target),
            options
        )
        when (format) {
            DocumentFormat.MARKDOWN -> MdWriter(out, doc).write()
            DocumentFormat.HTML -> HtmlWriter(out, doc, title).write()
        }
    }

    companion object {
        /**
         * A page's text as the converter reads it ([MdLines.prepare], then [ExactLayout.read]); with
         * [modelTables], the layout model's table regions settle tables the text alone left open.
         */
        fun layout(page: PdfiumPage, modelTables: List<LayoutBox>? = null): ExactPageLayout =
            ExactLayout.read(
                MdLines.prepare(page),
                modelTables,
                bracketsAsDrawn = true,
                ruledSections = true,
                inferWordGaps = true
            )
    }
}

/** Blocks that a page break split: a paragraph, list item, code block or table continued on the next page. */
internal object MdJoins {

    fun join(pages: List<MdPageBlocks>): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        // The block that ended the page before, a joined one included: a table can run over many pages.
        var tail: MdBlock? = null
        for (page in pages) {
            val blocks = page.blocks
            val last = out.lastOrNull()
            val first = blocks.firstOrNull()
            val joined = if (last != null && first != null && last === tail) joined(last, first) else null
            if (joined != null) {
                out[out.size - 1] = joined
                out += blocks.drop(1)
            } else {
                out += blocks
            }
            if (blocks.isNotEmpty()) tail = out.last()
        }
        return out
    }

    @Suppress("CyclomaticComplexMethod")
    private fun joined(last: MdBlock, first: MdBlock): MdBlock? {
        if (last is MdBlock.Table && first is MdBlock.Table) return tables(last, first)
        if (last is MdBlock.Code && first is MdBlock.Code && abs(last.left - first.left) < 1f) {
            return MdBlock.Code(last.page, last.lines + first.lines, last.blanks + first.blanks)
        }
        if (first !is MdBlock.Text) return null
        val lines = when (last) {
            is MdBlock.Text -> last.lines
            is MdBlock.Item -> last.lines
            else -> return null
        }
        if (!runsOn(lines, first.lines)) return null
        return when (last) {
            is MdBlock.Text -> MdBlock.Text(last.page, last.lines + first.lines, last.tag, last.title)
            is MdBlock.Item -> MdBlock.Item(
                last.page,
                last.marker,
                last.markerStart,
                last.textStart,
                last.lines + first.lines,
                last.markerLine
            )
        }
    }

    /** [next] carries on the paragraph [lines] ended a page with: same size, a full last line, no new start. */
    private fun runsOn(lines: List<MdLine>, next: List<MdLine>): Boolean {
        val end = lines.last()
        val start = next.first()
        val size = end.sizePt
        if (abs(start.sizePt - size) > SIZE_SLACK_PT || start.rtl != end.rtl) return false
        val right = lines.maxOf { it.end }
        val full = lines.size >= 2 && right - end.end <= size * FULL_LINE_EM
        if (!full) return false
        if (next.size >= 2 && start.start - next[1].start > size * INDENT_EM) return false
        val lower = start.text.firstOrNull()?.isLowerCase() == true
        return lower || !MdBlocks.endsSentence(end.text)
    }

    private fun tables(last: MdBlock.Table, first: MdBlock.Table): MdBlock? {
        val a = last.table
        val b = first.table
        if (a.columns != b.columns || a.edges.size != b.edges.size) return null
        if (a.edges.indices.any { abs(a.edges[it] - b.edges[it]) > EDGE_SLACK_PT }) return null
        var repeated = 0
        while (repeated < minOf(
                a.rows.size,
                b.rows.size
            ) - 1 && a.rowTexts(repeated) == b.rowTexts(repeated)
            ) repeated++
        return MdBlock.Table(last.page, a.joined(b, repeated))
    }

    private const val SIZE_SLACK_PT = 0.6f
    private const val FULL_LINE_EM = 2f
    private const val INDENT_EM = 0.8f
    private const val EDGE_SLACK_PT = 3f
}
