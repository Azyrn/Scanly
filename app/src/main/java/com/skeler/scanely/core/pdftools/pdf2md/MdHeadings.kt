/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfiumBookmark
import com.skeler.scanely.core.pdfeditor.engine.PdfiumLink
import com.skeler.scanely.core.pdftools.pdf2office.exact.TagKind
import kotlin.math.abs
import kotlin.math.roundToInt

/** The size most of the document's letters are set in, and how much of that text is bold. */
internal class MdBody(val sizePt: Float, val boldShare: Float)

/**
 * Which blocks are headings, and at what level. A tagged PDF's H1..H6 and the document outline say
 * so outright when they exist. Otherwise a heading is a short block that stands alone set larger
 * than the body (its level from how much larger, as HTML's h1 2em, h2 1.5em, h3 1.17em and the
 * Office and LaTeX defaults fall), or a short bold line at body size where the body is not bold.
 */
internal class MdHeadings(
    private val body: MdBody,
    private val outline: List<PdfiumBookmark>,
    private val pages: List<MdPageBlocks>
) {

    private var first: MdBlock? = null

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun levels(blocks: List<MdBlock>): Map<MdBlock, Int> {
        first = blocks.firstOrNull { it is MdBlock.Text }
        val out = HashMap<MdBlock, Int>()
        val tagged = blocks.any { it is MdBlock.Text && it.tag?.kind == TagKind.HEADING }
        val titles = outline.groupBy { it.page }
        val sized = ArrayList<Pair<MdBlock, Float>>()
        val bold = ArrayList<MdBlock>()
        val docTitles = ArrayList<MdBlock>()
        for (block in blocks) {
            val lines = when (block) {
                is MdBlock.Text -> block.lines
                is MdBlock.Item -> block.lines
                else -> continue
            }
            val text = if (block is MdBlock.Item) {
                block.marker + " " + lines.joinToString(
                    " "
                ) { it.text }
            } else {
                lines.joinToString(" ") { it.text }
            }
            val fromOutline = titles[block.page]?.firstOrNull { matches(it.title, text) }?.level
            val tag = (block as? MdBlock.Text)?.tag
            when {
                fromOutline != null -> out[block] = fromOutline.coerceIn(1, MAX_LEVEL)
                tagged && tag != null -> when {
                    (block as MdBlock.Text).title -> docTitles += block
                    tag.kind == TagKind.HEADING -> out[block] = tag.level.coerceIn(1, MAX_LEVEL)
                    // Word tags its Title style as a paragraph: a short block set far larger than the body is the title.
                    standsAlone(lines, text) && (sizeOf(lines) ?: 0f) >= body.sizePt * titleRatio(block) -> {
                        docTitles += block
                    }
                }
                !standsAlone(lines, text) -> Unit
                else -> {
                    val size = sizeOf(lines)
                    when {
                        size == null -> Unit
                        size >= body.sizePt * LARGER -> sized += block to size
                        block is MdBlock.Text && boldHeading(lines, text, size) -> bold += block
                    }
                }
            }
        }
        // A title above tagged headings takes the top level; the tree's H1 goes one below it.
        if (docTitles.isNotEmpty()) {
            out.replaceAll { _, level -> (level + 1).coerceAtMost(MAX_LEVEL) }
            docTitles.forEach { out[it] = 1 }
        }
        val clusters = clusters(sized.map { it.second })
        sized.forEach { (block, size) -> out[block] = clusters.levelOf(size) }
        val boldLevel = (clusters.deepest + 1).coerceIn(MIN_BOLD_LEVEL, MAX_LEVEL)
        bold.forEach { out[it] = boldLevel }
        return out
    }

    /** How much larger than the body a paragraph-tagged title must be: less for the document's first block. */
    private fun titleRatio(block: MdBlock): Float = if (block === first) FIRST_TITLE else LEVEL1

    private fun sizeOf(lines: List<MdLine>): Float? =
        lines.flatMap { it.spans }.filter { s -> s.text.any(Char::isLetter) }.minOfOrNull { it.sizePt }

    private fun standsAlone(lines: List<MdLine>, text: String): Boolean {
        if (lines.size > MAX_LINES || lines.any { it.rotated }) return false
        val t = text.trim()
        val letters = t.count(Char::isLetter)
        if (letters < MIN_LETTERS || letters * 2 < t.count { !it.isWhitespace() }) return false
        if (t.split(' ').size > MAX_WORDS) return false
        return t.last() !in NOT_HEADING_END
    }

    private fun boldHeading(lines: List<MdLine>, text: String, size: Float): Boolean =
        body.boldShare < BODY_BOLD_LIMIT && size >= body.sizePt * NOT_SMALLER && lines.size <= MAX_BOLD_LINES &&
            lines.all { it.allBold } && !text.trimEnd().endsWith(':') && !MdBlocks.endsSentence(text)

    private fun matches(title: String, text: String): Boolean {
        val a = normal(title)
        val b = normal(text)
        return a.isNotEmpty() && (
            a == b || b.startsWith(
                a
            ) && a.length * 2 >= b.length || a.startsWith(b) && b.length * 2 >= a.length
            )
    }

    private fun normal(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /** Distinct heading sizes, largest first, near-equal sizes as one. */
    private inner class Clusters(private val sizes: List<Float>, private val levels: List<Int>) {
        val deepest: Int get() = levels.maxOrNull() ?: 1

        fun levelOf(size: Float): Int {
            val i = sizes.indexOfFirst { abs(it - size) <= it * SAME_SIZE || size >= it }
            return levels[if (i < 0) sizes.size - 1 else i]
        }
    }

    private fun clusters(sizes: List<Float>): Clusters {
        val distinct = ArrayList<Float>()
        for (size in sizes.sortedDescending()) {
            if (distinct.isEmpty() || distinct.last() - size > distinct.last() * SAME_SIZE) distinct += size
        }
        val levels = ArrayList<Int>()
        for (size in distinct) {
            val ratio = size / body.sizePt
            val absolute = when {
                ratio >= LEVEL1 -> 1
                ratio >= LEVEL2 -> 2
                else -> LEVEL3_VALUE
            }
            levels += if (levels.isEmpty()) absolute else maxOf(absolute, levels.last() + 1).coerceAtMost(MAX_LEVEL)
        }
        return Clusters(distinct, levels)
    }

    companion object {
        @Suppress("CyclomaticComplexMethod")
        fun body(blocks: List<MdBlock>): MdBody {
            val bySize = HashMap<Int, Int>()
            var letters = 0
            var bold = 0
            for (block in blocks) {
                val lines = when (block) {
                    is MdBlock.Text -> block.lines
                    is MdBlock.Item -> block.lines
                    // A table's text is body text too: a page of one title and one table has its body in the table.
                    is MdBlock.Table -> block.table.rows.flatten().flatMap { it.lines }
                    else -> continue
                }
                for (span in lines.flatMap { it.spans }) {
                    val n = span.text.count(Char::isLetterOrDigit)
                    bySize.merge((span.sizePt * 2).roundToInt(), n, Int::plus)
                    letters += n
                    if (span.bold) bold += n
                }
            }
            val size = bySize.maxByOrNull { it.value }?.key?.div(2f) ?: DEFAULT_BODY
            return MdBody(size, if (letters == 0) 0f else bold.toFloat() / letters)
        }

        private const val DEFAULT_BODY = 10f
        private const val MAX_LEVEL = 6
        private const val MIN_BOLD_LEVEL = 2
        private const val MAX_LINES = 3
        private const val MAX_BOLD_LINES = 2
        private const val MAX_WORDS = 24
        private const val MIN_LETTERS = 2
        private const val LARGER = 1.12f
        private const val NOT_SMALLER = 0.95f
        private const val BODY_BOLD_LIMIT = 0.4f
        private const val SAME_SIZE = 0.05f
        private const val LEVEL1 = 1.6f
        private const val FIRST_TITLE = 1.2f
        private const val LEVEL2 = 1.3f
        private const val LEVEL3_VALUE = 3
        private val NOT_HEADING_END = setOf('.', ',', ';')
    }
}

/** GitHub-style anchors for the headings, so a link to a page inside the document points at a heading. */
internal class MdAnchors(private val headings: Map<MdBlock, Int>, private val pages: List<MdPageBlocks>) {
    private val slugs = HashMap<MdBlock, String>()
    private val byPage = HashMap<Int, MutableList<MdBlock>>()

    fun register(block: MdBlock, text: String) {
        if (block !in headings) return
        val base = slug(text)
        var slug = base
        var n = 1
        while (slug in used) slug = "$base-${n++}"
        used += slug
        slugs[block] = slug
        byPage.getOrPut(block.page) { ArrayList() } += block
    }

    private val used = HashSet<String>()

    fun slugOf(block: MdBlock): String? = slugs[block]

    /** The heading a link to a place in the document lands on; null when no heading is there. */
    fun target(link: PdfiumLink): String? {
        if (link.page < 0) return null
        val list = byPage[link.page] ?: return null
        val height = pages.getOrNull(link.page)?.heightPt ?: return null
        val y = if (link.destY.isNaN()) Float.NEGATIVE_INFINITY else height - link.destY
        val block = list.firstOrNull { it.bottom >= y - DEST_SLACK_PT } ?: list.last()
        return slugs[block]?.let { "#$it" }
    }

    companion object {
        private const val DEST_SLACK_PT = 4f

        /** GitHub's heading anchor: lowercase, punctuation dropped, spaces as hyphens. */
        fun slug(text: String): String = buildString {
            for (c in text.trim().lowercase()) {
                when {
                    c == ' ' -> append('-')
                    c.isLetterOrDigit() || c == '-' || c == '_' -> append(c)
                }
            }
        }
    }
}
