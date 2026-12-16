/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Running headers, footers and page numbers: text that belongs to the page, not the document. Found
 * as short blocks in the top or bottom band of a page that recur, digits aside, at about the same
 * height on many pages, and as lone page numbers in those bands.
 */
internal object MdFurniture {

    /** [edgeText]: on a one-page PDF also drop short text set apart at the edges ([MdEdgeText]); off, it is content. */
    fun remove(pages: List<MdPageBlocks>, edgeText: Boolean = false) {
        pages.singleOrNull()?.let { page ->
            val drop = page.blocks.filterTo(HashSet()) { it is MdBlock.Text && singlePageFurniture(it, page) }
            if (edgeText) {
                val body = MdHeadings.body(page.blocks).sizePt
                page.blocks.filterIsInstance<MdBlock.Text>()
                    .filterTo(drop) { inBand(it, page) && PAGE_NUMBER.matches(it.text.trim()) }
                drop += margins(page, body)
                drop += MdEdgeText.find(page, body)
            }
            page.blocks.removeAll { it in drop }
            return
        }
        val candidates = pages.flatMap { page ->
            page.blocks.filterIsInstance<MdBlock.Text>().filter { inBand(it, page) }.map { page to it }
        }
        val drop = repeated(candidates, pages.size)
        candidates.forEach { (_, block) -> if (PAGE_NUMBER.matches(block.text.trim())) drop += block }
        val body = MdHeadings.body(pages.flatMap { it.blocks })
        pages.forEach { page -> drop += margins(page, body.sizePt) }
        pages.forEach { page -> page.blocks.removeAll { it in drop } }
    }

    private fun repeated(candidates: List<Pair<MdPageBlocks, MdBlock.Text>>, pageCount: Int): HashSet<MdBlock> {
        val byKey = candidates.groupBy { (page, block) -> key(block.text) to (block.top < page.heightPt / 2) }
        val minPages = maxOf(MIN_REPEAT, minOf(MAX_REPEAT_NEEDED, ceil(pageCount * REPEAT_SHARE).toInt()))
        val drop = HashSet<MdBlock>()
        for ((key, found) in byKey) {
            if (key.first.isEmpty()) continue
            val ys = found.map { (_, b) -> b.top }.sorted()
            val median = ys[ys.size / 2]
            val near = found.filter { (_, b) -> abs(b.top - median) <= SAME_HEIGHT_PT }
            if (near.map { it.first.index }.distinct().size >= minPages) near.forEach { drop += it.second }
        }
        return drop
    }

    private fun margins(page: MdPageBlocks, bodySize: Float): List<MdBlock> {
        val h = page.heightPt
        val text = page.blocks.filterIsInstance<MdBlock.Text>().filter {
            it.lines.size <= MAX_LINES && it.sizePt < bodySize * TITLE
        }
        val top = text.filter { it.bottom <= h * TOP_BAND }
        val bottom = text.filter { it.top >= h * (1 - BOTTOM_BAND) }
        val rest = page.blocks.filter { it !in top && it !in bottom && (it !is MdBlock.Image || it.image.path != null) }
        if (rest.isEmpty()) return emptyList()
        val start = rest.minOf { it.top }
        val end = rest.maxOf { it.bottom }

        // Text set smaller than the body needs a line's gap to stand apart; at body size, a paragraph's
        // gap is not enough (the last paragraph of a page sits there too).
        fun gap(block: MdBlock.Text) = bodySize * if (block.sizePt < bodySize * SMALL) GAP_EM else WIDE_GAP_EM
        return top.filter { start - it.bottom >= gap(it) } + bottom.filter { it.top - end >= gap(it) }
    }

    private fun singlePageFurniture(block: MdBlock.Text, page: MdPageBlocks): Boolean {
        val text = block.text.trim()
        if (block.lines.all { it.rotated }) {
            val atEdge = block.right <= page.widthPt * SIDE_BAND || block.left >= page.widthPt * (1 - SIDE_BAND)
            return atEdge && SIDE_STAMP.containsMatchIn(text)
        }
        if (block.lines.size != 1 || !inBand(block, page)) return false
        if (text.any(Char::isDigit)) return PAGE_NUMBER.matches(text) && !SINGLE_PAGE_NOTE.matches(text)
        return ROMAN_FOLIO.matches(text)
    }

    private fun inBand(block: MdBlock.Text, page: MdPageBlocks): Boolean {
        if (block.lines.size > MAX_LINES) return false
        val band = page.heightPt * BAND
        return block.bottom <= band || block.top >= page.heightPt - band
    }

    /** The text with every number as one mark: "Page 3 of 12" and "Page 4 of 12" are one running footer. */
    private fun key(text: String): String =
        text.lowercase().replace(DIGITS, "#").replace(SPACES, " ").trim()

    private const val SIDE_BAND = 0.1f
    private val SIDE_STAMP = Regex(
        """^(?:arXiv:\s*(?:\d{4}\.\d{4,5}|[a-z.-]+/\d{7})(?:v\d+)?\b|""" +
            """downloaded (?:from|by)\s+\S|distributed under licen[cs]e\b)""",
        RegexOption.IGNORE_CASE
    )
    private val SINGLE_PAGE_NOTE = Regex("""page\s+1\s+(?:of|/)\s+1""", RegexOption.IGNORE_CASE)
    private val ROMAN_FOLIO = Regex(
        """[-–—|\[(]?\s*(?=[ivxlcdm])m{0,3}(?:cm|cd|d?c{0,3})(?:xc|xl|l?x{0,3})(?:ix|iv|v?i{0,3})\s*[-–—|\])]?""",
        RegexOption.IGNORE_CASE
    )
    private const val BAND = 0.12f
    private const val MAX_LINES = 3
    private const val MIN_REPEAT = 2
    private const val MAX_REPEAT_NEEDED = 4
    private const val REPEAT_SHARE = 0.25f
    private const val SAME_HEIGHT_PT = 8f
    private const val TOP_BAND = 0.09f
    private const val BOTTOM_BAND = 0.08f
    private const val TITLE = 1.15f
    private const val SMALL = 0.95f
    private const val GAP_EM = 1.0f
    private const val WIDE_GAP_EM = 2.0f
    private val DIGITS = Regex("""[0-9٠-٩۰-۹]+""")
    private val SPACES = Regex("""\s+""")
    private val PAGE_NUMBER = Regex(
        """^[-–—|\[(]?\s*(?:(?:page|pg\.?|p\.|seite|página|pagina|страница|صفحة)\s*)?""" +
            """(?:[0-9٠-٩۰-۹]{1,4}|[ivxlcdm]{1,7})(?:\s*(?:/|of|de|sur|von|из|من)\s*[0-9٠-٩۰-۹]{1,4})?\s*[-–—|\])]?$""",
        RegexOption.IGNORE_CASE
    )
}
