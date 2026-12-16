/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

/**
 * The "Remove headers and footers" switch on a one-page PDF: short text set apart at the top or
 * bottom edge (a running title, a source line, a folio with words) and long rotated notices along a
 * side. A one-page PDF has no repetition to prove such text is furniture, and on an invoice or a
 * letter it is content (the letterhead, the bank details), so this runs only when the user asks.
 */
internal object MdEdgeText {

    fun find(page: MdPageBlocks, bodySize: Float): List<MdBlock> {
        if (bodyLines(page) < MIN_BODY_LINES) return emptyList()
        val sides = page.blocks.filterIsInstance<MdBlock.Text>().filter { sideNotice(it, page, bodySize) }
        val content = page.blocks.filter { it !in sides && (it !is MdBlock.Image || it.image.path != null) }
        return sides + edge(content, page.heightPt, bodySize, top = true) +
            edge(content, page.heightPt, bodySize, top = false)
    }

    private fun bodyLines(page: MdPageBlocks): Int = page.blocks.sumOf { block ->
        when (block) {
            is MdBlock.Text -> block.lines.count { !it.rotated }
            is MdBlock.Item -> block.lines.size
            is MdBlock.Table -> block.table.rows.size
            else -> 0
        }
    }

    private fun sideNotice(block: MdBlock.Text, page: MdPageBlocks, bodySize: Float): Boolean {
        val atSide = block.right <= page.widthPt * SIDE_BAND || block.left >= page.widthPt * (1 - SIDE_BAND)
        return block.lines.all { it.rotated } && block.bottom - block.top > bodySize * MIN_SIDE_EM && atSide
    }

    /** The run of edge blocks from the top (or bottom) that the rest of the page stands clear of. */
    private fun edge(content: List<MdBlock>, height: Float, body: Float, top: Boolean): List<MdBlock> {
        val sorted = content.sortedBy { reach(it, height, top, farSide = false) }
        val start = sorted.firstOrNull()?.let { reach(it, height, top, farSide = false) } ?: 0f
        var inside = 0f
        var gap = Float.POSITIVE_INFINITY
        for ((index, block) in sorted.withIndex()) {
            if (reach(block, height, top, farSide = false) - inside >= gap) return sorted.take(index)
            val far = reach(block, height, top, farSide = true)
            val required = (block as? MdBlock.Text)
                ?.takeIf { far - start <= body * MAX_BAND_EM }
                ?.let { marginGap(it, far / height, body, top) }
                ?: return emptyList()
            gap = minOf(gap, required)
            inside = maxOf(inside, far)
        }
        return emptyList()
    }

    /** How far [block]'s near edge (or, [farSide], its far edge) is from the top or bottom of the page. */
    private fun reach(block: MdBlock, height: Float, top: Boolean, farSide: Boolean): Float = when {
        top -> if (farSide) block.bottom else block.top
        else -> height - if (farSide) block.top else block.bottom
    }

    /** The gap [block] needs from the content to be edge text, or null when it is not edge text. */
    private fun marginGap(block: MdBlock.Text, depth: Float, body: Float, top: Boolean): Float? {
        if (!short(block, body)) return null
        val distinctive = distinctive(block, body)
        val band = if (distinctive) INNER_BAND else BAND
        val wordLimit = if (distinctive || depth <= BOTTOM_BAND) MARGIN_WORDS else SHORT_WORDS
        if (depth > band || block.text.count(Char::isWhitespace) >= wordLimit) return null
        return gapFor(block, body, top, distinctive)
    }

    /** A folio, a web address or text set smaller than the body: furniture by look, not only by place. */
    private fun distinctive(block: MdBlock.Text, body: Float): Boolean {
        val text = block.text
        val marked = EDGE_NUMBER.containsMatchIn(text) || text.startsWith("https://") || text.startsWith("http://")
        return marked || block.sizePt < body * SMALL
    }

    private fun gapFor(block: MdBlock.Text, body: Float, top: Boolean, distinctive: Boolean): Float? = when {
        distinctive -> body * NARROW_GAP_EM
        top && block.lines.any { it.allBold } -> null
        top && block.sizePt >= body * TITLE -> body * WIDE_GAP_EM
        else -> body * GAP_EM
    }

    private fun short(block: MdBlock.Text, body: Float): Boolean =
        !block.title && block.tag == null && block.lines.size <= MAX_LINES && block.sizePt < body * MARGIN_SIZE

    private const val MIN_BODY_LINES = 6
    private const val SIDE_BAND = 0.1f
    private const val MIN_SIDE_EM = 5f
    private const val MAX_BAND_EM = 3.5f
    private const val BAND = 0.12f
    private const val INNER_BAND = 0.15f
    private const val BOTTOM_BAND = 0.08f
    private const val MAX_LINES = 3
    private const val MARGIN_SIZE = 1.35f
    private const val SMALL = 0.95f
    private const val TITLE = 1.15f
    private const val SHORT_WORDS = 9
    private const val MARGIN_WORDS = 21
    private const val NARROW_GAP_EM = 0.65f
    private const val GAP_EM = 1.0f
    private const val WIDE_GAP_EM = 2.0f
    private val EDGE_NUMBER = Regex("""^\p{Nd}{1,4}(?:\s|$)|(?:^|\s)\p{Nd}{1,4}$""")
}
