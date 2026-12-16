/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
package com.skeler.scanely.core.pdftools.pdf2md

import com.skeler.scanely.core.pdfeditor.engine.PdfPageTags
import com.skeler.scanely.core.pdftools.pdf2office.LayoutBox
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTable
import com.skeler.scanely.core.pdftools.pdf2office.exact.ExactTags
import com.skeler.scanely.core.pdftools.pdf2office.exact.ListLabel
import com.skeler.scanely.core.pdftools.pdf2office.exact.TagBlock
import kotlin.math.abs
import kotlin.math.roundToInt

/** A block of a page in reading order, before the document decides what its paragraphs are. */
internal sealed class MdBlock(val page: Int) {
    abstract val left: Float
    abstract val top: Float
    abstract val right: Float
    abstract val bottom: Float

    /** Lines of one paragraph (a heading too: which ones are is a document decision). */

    /** [title]: the tagged PDF calls it the document's Title (Word's Title style), above its H1s. */
    class Text(page: Int, val lines: List<MdLine>, val tag: TagBlock?, val title: Boolean = false) : MdBlock(page) {
        override val left get() = lines.minOf { it.left }
        override val top get() = lines.first().top
        override val right get() = lines.maxOf { it.right }
        override val bottom get() = lines.last().bottom
        val sizePt: Float get() = lines.maxOf { it.sizePt }
        val text: String get() = lines.joinToString(" ") { it.text }
    }

    /** A list item: its marker as drawn, where the marker and the text start, and the text's lines. */
    class Item(
        page: Int,
        val marker: String,
        val markerStart: Float,
        val textStart: Float,
        val lines: List<MdLine>,
        val markerLine: MdLine
    ) : MdBlock(page) {
        override val left get() = minOf(markerLine.left, lines.minOf { it.left })
        override val top get() = markerLine.top
        override val right get() = lines.maxOf { it.right }
        override val bottom get() = lines.last().bottom
    }

    /** Monospaced lines; [blanks] is how many empty lines came before each. */
    class Code(page: Int, val lines: List<MdLine>, val blanks: List<Int>) : MdBlock(page) {
        override val left get() = lines.minOf { it.left }
        override val top get() = lines.first().top
        override val right get() = lines.maxOf { it.right }
        override val bottom get() = lines.last().bottom
    }

    class Table(page: Int, val table: MdTable) : MdBlock(page) {
        override val left get() = table.left
        override val top get() = table.top
        override val right get() = table.right
        override val bottom get() = table.bottom
    }

    class Image(page: Int, val image: MdImage) : MdBlock(page) {
        override val left get() = image.left
        override val top get() = image.top
        override val right get() = image.right
        override val bottom get() = image.bottom
    }
}

/** One page's blocks in reading order. [ocr]: its text was recognised from its picture. */
internal class MdPageBlocks(
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
    val blocks: MutableList<MdBlock>,
    val ocr: Boolean
)

/** A page read into [MdBlock]s: lines in reading order ([MdOrder]) grouped into paragraphs, items and code. */
internal object MdBlocks {

    fun page(index: Int, input: MdPage, keepUntagged: Boolean = false): MdPageBlocks {
        val layout = input.layout
        val tags = layout.tags?.let(::ExactTags)
        var lines = MdLines.lines(layout, input.links)
        // Text in no structure element at all is an artifact; text in one the paragraph reader does not name
        // (Chrome puts a list item's wrapped lines in NonStruct) is still content.
        val pageTags = layout.tags
        if (!keepUntagged && pageTags != null && trustsArtifacts(lines, pageTags)) {
            lines = lines.filter { pageTags.node(it.mcid) >= 0 }
        }
        // A table found only by aligned text, its cells sentences: columns of prose that line up by chance.
        val (prose, kept) = layout.tables.partition { !ruled(it, input, layout.heightPt) && proseCells(it) }
        lines = lines + prose.flatMap { t -> t.rows.flatMap { r -> r.cells.flatMap { it.segments } } }
            .filter { it.tokens.isNotEmpty() }.map { MdLines.line(it, layout.heightPt, input.links) }
        lines = MdScripts.merge(lines)
        // A mark on a picture (a circled "1" over a screenshot) labels the picture, not the text.
        val figures = input.images.filter { image ->
            image.right - image.left < layout.widthPt * 0.75f || image.bottom - image.top < layout.heightPt * 0.75f
        }
        lines = lines.filter { line -> line.letters > MAX_LABEL || figures.none { line.inside(it) } }
        val pageTables = PageTables(input, kept)
        lines = pageTables.remaining(lines)
        // A picture under the text (a scan, a page background) is not a figure of its own.
        val images = input.images.filter { image -> lines.none { it.inside(image) } }
        val items = lines.map { MdItem.Text(it) } + pageTables.tables.map { MdItem.Grid(it) } +
            images.map { MdItem.Picture(it) }
        val rtlLetters = lines.filter { it.rtl }.sumOf { it.letters }
        val ordered = MdOrder.order(items, rtl = rtlLetters * 2 > lines.sumOf { it.letters })
        val blocks = Grouper(index, pitches(ordered), tags, layout.tags).group(ordered)
        return MdPageBlocks(index, layout.widthPt, layout.heightPt, blocks.toMutableList(), input.ocr)
    }

    private class PageTables(private val input: MdPage, kept: List<ExactTable>) {
        val tables = kept.mapTo(ArrayList()) { t ->
            val table = MdTable.of(t, input.layout.heightPt, input.links)
            if (input.verticalBorder(table)) table else MdChannels.split(table)
        }

        fun remaining(source: List<MdLine>): List<MdLine> {
            var lines = source
            for (region in input.tableRegions.orEmpty()) lines = recover(region, lines)
            val streams = MdStream.find(lines.filter { line -> tables.none { line.overlaps(it) } })
            tables += streams.map { it.table }
            val used = streams.flatMapTo(HashSet()) { it.lines }
            return lines.filter { it !in used }
        }

        private fun recover(region: LayoutBox, lines: List<MdLine>): List<MdLine> {
            val overlaps = tables.filter { t ->
                t.right > region.left && t.left < region.right && t.bottom > region.top && t.top < region.bottom
            }
            if (overlaps.any { input.verticalBorder(it) }) return lines
            val prior = overlaps.associateWith { t -> t.rows.flatten().flatMap { it.lines } }
            val candidate = MdStream.region(lines + prior.values.flatten(), region) ?: return lines
            if (overlaps.any { it.covers(candidate.table) }) return lines
            val consumed = candidate.lines.toHashSet()
            val replaced = prior.filterValues { cells -> cells.any { it in consumed } }
            tables.removeAll(replaced.keys)
            tables += candidate.table
            return (lines + replaced.values.flatten()).filter { it !in consumed } + candidate.outside
        }

        private fun MdTable.covers(candidate: MdTable): Boolean {
            val across = left <= candidate.left + 4 && right >= candidate.right - 4
            val down = top <= candidate.top + 4 && bottom >= candidate.bottom - 4
            return across && down && columns >= candidate.columns
        }

        private fun MdPage.verticalBorder(table: MdTable): Boolean = rules.any { r ->
            r.top - r.bottom > r.right - r.left && r.left in table.left..table.right &&
                layout.heightPt - r.top < table.bottom && layout.heightPt - r.bottom > table.top
        }

        private fun MdLine.overlaps(table: MdTable): Boolean =
            left < table.right && right > table.left && top < table.bottom && bottom > table.top
    }

    /** A ruling line of the page runs inside the table: its grid is drawn. */
    private fun ruled(table: ExactTable, input: MdPage, pageHeight: Float): Boolean = input.rules.any { r ->
        val top = pageHeight - r.top
        val bottom = pageHeight - r.bottom
        val across = r.right > table.box.left && r.left < table.box.right
        across && bottom > table.box.top - RULE_SLACK_PT && top < table.box.bottom + RULE_SLACK_PT
    }

    /** Most cells hold a sentence's worth of words. */
    private fun proseCells(table: ExactTable): Boolean {
        val words = table.rows.flatMap { it.cells }.map {
            it.text.split(
                ' '
            ).count(String::isNotBlank)
        }.filter { it > 0 }.sorted()
        return words.isNotEmpty() && words[words.size / 2] >= PROSE_CELL_WORDS
    }

    private fun MdLine.inside(image: MdImage): Boolean {
        val x = (left + right) / 2
        val y = (top + bottom) / 2
        return x in image.left..image.right && y in image.top..image.bottom
    }

    /**
     * A tagged PDF marks running headers, footers and page numbers as artifacts: text in no structure
     * element. Only trusted where most of the page's text is tagged; some writers tag nothing.
     */
    private fun trustsArtifacts(lines: List<MdLine>, tags: PdfPageTags): Boolean {
        val tagged = lines.filter { tags.node(it.mcid) >= 0 }.sumOf { it.letters }
        return tagged >= lines.sumOf { it.letters } * TAGGED_SHARE
    }

    /** The usual baseline pitch of each size's lines on the page, from consecutive aligned lines. */
    private fun pitches(ordered: List<MdItem>): Map<Int, Float> {
        val bins = HashMap<Int, HashMap<Int, Int>>()
        var previous: MdLine? = null
        for (item in ordered) {
            val line = (item as? MdItem.Text)?.line
            val last = previous
            if (line != null && last != null && abs(line.sizePt - last.sizePt) < SIZE_SLACK_PT) {
                val d = line.baseline - last.baseline
                if (d in line.sizePt * MIN_PITCH_EM..line.sizePt * MAX_PITCH_EM && abs(
                        line.start - last.start
                    ) < line.sizePt
                ) {
                    bins.getOrPut(sizeKey(line.sizePt)) { HashMap() }.merge((d * PITCH_BINS).roundToInt(), 1, Int::plus)
                }
            }
            previous = line
        }
        return bins.mapValues { (_, counts) -> counts.maxBy { it.value }.key / PITCH_BINS }
    }

    fun sizeKey(size: Float): Int = (size * 2).roundToInt()

    private enum class Kind { PARA, ITEM, CODE }

    private class Marker(val text: String, val strong: Boolean, val rest: MdLine) {
        companion object {
            /** A list marker opening [line]: a bullet, or a counter such as "3." or "(b)" before its text. */
            @Suppress("CyclomaticComplexMethod")
            fun parse(line: MdLine): Marker? {
                if (line.rotated || line.spans.size < 2 && line.spans.first().text.length < 2) return null
                val first = line.spans.first()
                val t = first.text
                if (t.length > 1 && t[0] in STRONG_BULLETS && !t[1].isWhitespace()) {
                    val cut = first.x0 + (first.x1 - first.x0) / t.length
                    val glued = MdSpan(
                        t.substring(1),
                        first.bold, first.italic, first.mono, first.link, false, cut, first.x1, first.sizePt
                    )
                    return Marker(t.substring(0, 1), true, rest(line, listOf(glued) + line.spans.drop(1)))
                }
                if (line.spans.size < 2) return null
                val label = ListLabel.parse(t) ?: return null
                if (label.format == "decimal" && label.value > MAX_COUNTER) return null
                val strong = t.length == 1 && t[0] in STRONG_BULLETS
                return Marker(t, strong, rest(line, line.spans.drop(1)))
            }

            private fun rest(line: MdLine, spans: List<MdSpan>): MdLine {
                val left = if (line.rtl) line.left else spans.minOf { it.x0 }
                val right = if (line.rtl) spans.maxOf { it.x1 } else line.right
                val first = spans.first()
                val unspaced = listOf(
                    MdSpan(
                        first.text, first.bold, first.italic, first.mono, first.link, false, first.x0, first.x1,
                        first.sizePt
                    )
                ) + spans.drop(1)
                return MdLine(
                    unspaced, left, line.top, right, line.bottom, line.baseline, line.sizePt, line.rtl, false, line.mcid
                )
            }
        }
    }

    private class Open(val kind: Kind, first: MdLine, val marker: Marker?, val markerLine: MdLine) {
        val lines = arrayListOf(first)
        val blanks = arrayListOf(0)
        val textStart: Float = first.start
        val minStart: Float get() = lines.minOf { it.start }
        val maxEnd: Float get() = lines.maxOf { it.end }

        /** Where the column the paragraph is in now starts in [lines]: it may run on from the foot of the one before. */
        var column = 0
    }

    private class Grouper(val page: Int, val pitches: Map<Int, Float>, val tags: ExactTags?, val tree: PdfPageTags?) {
        val out = ArrayList<MdBlock>()
        var open: Open? = null

        fun group(ordered: List<MdItem>): List<MdBlock> {
            for (item in ordered) {
                when (item) {
                    is MdItem.Text -> add(item.line)
                    is MdItem.Grid -> {
                        flush()
                        out += MdBlock.Table(page, item.table)
                    }
                    is MdItem.Picture -> {
                        flush()
                        out += MdBlock.Image(page, item.image)
                    }
                }
            }
            flush()
            return out
        }

        @Suppress("CyclomaticComplexMethod")
        private fun add(line: MdLine) {
            val o = open
            if (o != null && sameRow(o.lines.last(), line)) {
                val joined = joinRow(o.lines.last(), line)
                // A marker drawn apart from its text ("•", a tab, "first item"): the row is a list item.
                if (o.kind == Kind.PARA && o.lines.size == 1) {
                    open = start(joined, Marker.parse(joined))
                    return
                }
                o.lines[o.lines.size - 1] = joined
                return
            }
            val marker = Marker.parse(line)
            if (o != null && runsIntoColumn(o, line, marker)) {
                o.column = o.lines.size
                o.blanks += 0
                o.lines += line
                return
            }
            if (o != null && continues(o, line, marker)) {
                if (o.kind == Kind.CODE) o.blanks += codeBlanks(o, line) else o.blanks += 0
                o.lines += line
            } else {
                flush()
                open = start(line, marker)
            }
        }

        private fun start(line: MdLine, marker: Marker?): Open = when {
            marker != null -> Open(Kind.ITEM, marker.rest, marker, line)
            line.allMono && !line.rotated -> Open(Kind.CODE, line, null, line)
            else -> Open(Kind.PARA, line, null, line)
        }

        private fun flush() {
            val o = open ?: return
            open = null
            out += when (o.kind) {
                Kind.PARA -> o.lines.first().let { first ->
                    val tag = tagOf(first)
                    MdBlock.Text(
                        page,
                        o.lines.toList(),
                        tag,
                        tag != null && tree?.structure?.types?.get(tag.node) == "Title"
                    )
                }
                Kind.CODE -> MdBlock.Code(page, o.lines.toList(), o.blanks.toList())
                Kind.ITEM -> MdBlock.Item(
                    page,
                    o.marker!!.text,
                    o.markerLine.start,
                    o.textStart,
                    o.lines.toList(),
                    o.markerLine
                )
            }
        }

        private fun tagOf(line: MdLine): TagBlock? = if (line.mcid >= 0) tags?.block(line.mcid) else null

        /** On one baseline and after it: two segments of one line, split by a wide gap. */
        private fun sameRow(last: MdLine, line: MdLine): Boolean =
            !line.rotated && !last.rotated && line.rtl == last.rtl &&
                abs(line.baseline - last.baseline) <= maxOf(line.sizePt, last.sizePt) * SAME_ROW &&
                line.start >= last.end - ROW_OVERLAP_PT

        private fun joinRow(last: MdLine, line: MdLine): MdLine {
            val first = line.spans.first()
            val spans = last.spans + MdSpan(
                first.text, first.bold, first.italic, first.mono, first.link, true, first.x0, first.x1, first.sizePt
            ) + line.spans.drop(1)
            return MdLine(
                spans, minOf(last.left, line.left), minOf(last.top, line.top), maxOf(last.right, line.right),
                maxOf(last.bottom, line.bottom), last.baseline, maxOf(last.sizePt, line.sizePt), last.rtl, false,
                last.mcid
            )
        }

        @Suppress("CyclomaticComplexMethod", "ComplexCondition")
        private fun continues(o: Open, line: MdLine, marker: Marker?): Boolean {
            val last = o.lines.last()
            if (line.rotated || last.rotated || line.rtl != last.rtl) return false
            val size = last.sizePt
            if (abs(line.sizePt - size) > maxOf(SIZE_SLACK_PT, size * SIZE_SLACK)) return false
            val d = line.baseline - last.baseline
            if (d < size * MIN_DROP_EM) return false
            if (o.kind == Kind.CODE) return codeContinues(o, line, d)
            if (line.allMono) return false
            if (d > expectedDrop(o, line)) return false
            val tol = maxOf(ALIGN_PT, size * ALIGN_EM)
            val inColumn = o.lines.size - o.column
            val ref = when {
                o.kind == Kind.ITEM && o.column == 0 -> o.textStart
                o.column > 0 -> o.lines[o.column].start
                inColumn >= 2 -> o.lines[1].start
                else -> o.lines[0].start
            }
            val aligned = abs(line.start - ref) <= tol ||
                o.kind == Kind.ITEM && marker == null && abs(line.start - o.markerLine.start) <= tol
            val firstIndent = o.kind == Kind.PARA && o.lines.size == 1 && line.start < ref - tol &&
                ref - line.start <= size * MAX_INDENT_EM
            val centred = abs((line.start + line.end) - (last.start + last.end)) <= tol * 2 && line.start > ref + tol
            // A hanging indent (a reference list's entries): a full first line, the lines after it indented.
            val hanging = o.kind == Kind.PARA && o.lines.size == 1 && marker == null && line.start > ref + tol &&
                line.start - ref <= size * MAX_INDENT_EM && maxOf(last.end, line.end) - last.end <= size * SHORT_LINE_EM
            if (!aligned && !firstIndent && !centred && !hanging) return false
            if (line.start >= last.end || line.end <= last.start) return false
            val right = maxOf(o.maxEnd, line.end)
            // Short only if the next line's first word would have fitted after it: a long word (a web
            // address) wraps early without ending the paragraph.
            val room = right - last.end
            val nextWord = line.spans.first().let { it.x1 - it.x0 }
            val lastShort = room > size * SHORT_LINE_EM && room > nextWord + size * SPACE_EM
            if (marker != null && (marker.strong || o.kind == Kind.ITEM || lastShort)) return false
            if (lastShort && endsSentence(last.text)) return false
            // A bold line ending early over plain text: a heading set without space below it.
            if (o.lines.size == 1 && last.allBold && !line.allBold && lastShort) return false
            return true
        }

        /**
         * [line] tops the next column and carries on the paragraph that filled the foot of the last one:
         * the paragraph's last line is full and does not end a sentence (or [line] starts in lower case).
         */
        @Suppress("CyclomaticComplexMethod")
        private fun runsIntoColumn(o: Open, line: MdLine, marker: Marker?): Boolean {
            val last = o.lines.last()
            if (o.kind == Kind.CODE || marker != null || line.allMono) return false
            if (line.rotated || last.rotated || line.rtl != last.rtl) return false
            val size = last.sizePt
            if (abs(line.sizePt - size) > maxOf(SIZE_SLACK_PT, size * SIZE_SLACK)) return false
            if (line.baseline >= last.baseline || line.start < last.end) return false
            if (o.lines.size - o.column < 2 || o.maxEnd - last.end > size * FULL_LINE_EM) return false
            return line.text.firstOrNull()?.isLowerCase() == true || !endsSentence(last.text)
        }

        /** How far below the last line the next one may sit and still be in the same paragraph. */
        private fun expectedDrop(o: Open, line: MdLine): Float {
            val size = line.sizePt
            if (o.lines.size - o.column >= 2) {
                val pitch = o.lines.last().baseline - o.lines[o.lines.size - 2].baseline
                return pitch * PITCH_SLACK + PITCH_SLACK_PT
            }
            val usual = pitches[sizeKey(size)] ?: (size * DEFAULT_PITCH_EM)
            return maxOf(usual * PITCH_SLACK + PITCH_SLACK_PT, size * MIN_PARA_GAP_EM)
        }

        private fun codePitch(o: Open, line: MdLine): Float {
            if (o.lines.size >= 2) {
                // The median: baselines snap to the device's pixel grid, so single drops differ by a point.
                val drops = (1 until o.lines.size).map {
                    (o.lines[it].baseline - o.lines[it - 1].baseline) / (o.blanks[it] + 1)
                }.sorted()
                return drops[drops.size / 2]
            }
            return pitches[sizeKey(line.sizePt)] ?: (line.sizePt * DEFAULT_PITCH_EM)
        }

        private fun codeContinues(o: Open, line: MdLine, d: Float): Boolean {
            if (!line.allMono || line.start < o.minStart - maxOf(ALIGN_PT, line.sizePt * ALIGN_EM)) return false
            val pitch = codePitch(o, line)
            val steps = (d / pitch).roundToInt()
            return steps in 1..MAX_CODE_STEPS && abs(d - steps * pitch) <= pitch * CODE_PITCH_SLACK
        }

        private fun codeBlanks(o: Open, line: MdLine): Int {
            val d = line.baseline - o.lines.last().baseline
            return ((d / codePitch(o, line)).roundToInt() - 1).coerceAtLeast(0)
        }
    }

    fun endsSentence(text: String): Boolean {
        val t = text.trimEnd().trimEnd('"', '\'', ')', '”', '’', '»', '*')
        return t.isNotEmpty() && t.last() in SENTENCE_END
    }

    private const val TAGGED_SHARE = 0.5f
    private const val MAX_LABEL = 3
    private const val RULE_SLACK_PT = 2f
    private const val PROSE_CELL_WORDS = 5
    private const val SIZE_SLACK_PT = 0.6f
    private const val SIZE_SLACK = 0.08f
    private const val MIN_PITCH_EM = 0.95f
    private const val MAX_PITCH_EM = 1.9f
    private const val PITCH_BINS = 2f
    private const val SAME_ROW = 0.35f
    private const val ROW_OVERLAP_PT = 0.5f
    private const val MIN_DROP_EM = 0.6f
    private const val ALIGN_PT = 2f
    private const val ALIGN_EM = 0.3f
    private const val MAX_INDENT_EM = 4f
    private const val SHORT_LINE_EM = 2.5f
    private const val FULL_LINE_EM = 2f
    private const val SPACE_EM = 0.3f
    private const val PITCH_SLACK = 1.2f
    private const val PITCH_SLACK_PT = 0.5f
    private const val DEFAULT_PITCH_EM = 1.25f
    private const val MIN_PARA_GAP_EM = 1.35f
    private const val MAX_CODE_STEPS = 5
    private const val CODE_PITCH_SLACK = 0.12f
    private const val MAX_COUNTER = 999
    private const val STRONG_BULLETS = "•◦▪▫■□●○◆◇‣⁃∙·➢➤►▶✓✔"
    private val SENTENCE_END = setOf('.', '!', '?', ':', '。', '؟', '!')
}
